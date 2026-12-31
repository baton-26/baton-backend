#!/bin/bash
# 관리자가 준비한 경로와 실행 환경만 사용한다. 비밀값이나 배포 상태를 셸 코드로 읽지 않는다.

# 두 저장소와 운영자 설치가 같은 파일을 잠근다. 프로세스 종료 시 잠금도 해제된다.
lock_deployment() {
    exec 9>"${home:?}/deploy.lock"
    flock -w "$1" 9 || { echo "다른 배포가 진행 중입니다." >&2; return 1; }
}

# 최초 이전을 시작한 뒤에는 기존 단일 서비스 배포·설치가 전환 기록을 덮어쓸 수 없다.
require_legacy_routes() {
    local file="${home:?}/state/bluegreen.json"
    # 상태 파일이 사라져도 전환용 프록시가 남았다면 기존 앱을 교체하지 않는다.
    local proxy
    proxy=$(docker ps -aq --filter "label=com.docker.compose.project=${app_project:-baton-app}" \
        --filter label=com.docker.compose.service=nginx --filter label=kr.baton.routes) || return 1
    [[ ! -e $file && ! -L $file && -z $proxy ]] || {
        echo 'Blue-Green 연결 상태를 확인하세요. 기존 방식의 변경을 차단합니다.' >&2
        return 1
    }
}

# 이미 보유한 배포 잠금과 프로젝트를 내부 상태 도구에 전달한다.
route_state() {
    python3 -I -B "$bundle/scripts/bluegreen/routes.py" "$home" "$app_project" "$registry" "$@"
}

# 앱 외의 구성은 그대로 두고 검토한 Compose 변경만 순서대로 추가한다.
check_bundle_update() {
    local current=$1 next=$2
    diff -qr "$current/nginx" "$next/nginx" || return 1
    diff -qr -x compose.app.yml "$current/docker" "$next/docker" || return 1
    local before="$current/docker/compose.app.yml" after="$next/docker/compose.app.yml"
    [[ -f "$before" && ! -L "$before" && -f "$after" && ! -L "$after" ]] || return 1
    if cmp -s "$before" "$after"; then return 0; fi

    # 두 끝의 해시를 쌍으로 비교해 역방향 교체와 다른 서비스 변경을 거부한다.
    local original=a7f482e49cebabaa76c82ded78d56dae64ce377f15a97811eb479adf776b71d4
    local signup=bd3d3388771b63cffceb155e47779fcf04798636eed2670843d3a7c20d8d3023
    local notification=bf523f9794b4fb089e549fd3a073f07d2ff72e76827de5eeb2bd788ec269ee9d
    local google=3898a65484266565a8b3826d8177213b3d006d81ac5a774e0c75d30fe89f4781
    local kakao=efe4e6211b9004f9c2f6803d25753ea27d77f31f6623eb38b2f6c873f9255aef
    local naver=ab464b25f1587b1b4e789ca0b61767f0db3db76da2efc98b611e92629135678b
    local from to
    from=$(sha256sum < "$before") || return 1
    to=$(sha256sum < "$after") || return 1
    case "${from%% *}:${to%% *}" in
        "$original:$signup"|"$signup:$notification"|"$notification:$google"|"$google:$kakao"|"$kakao:$naver") return 0 ;;
        *) echo "승인된 가입·알림·소셜 로그인 설정 외의 Compose 변경입니다." >&2; return 1 ;;
    esac
}

# 서버의 역할과 데이터 EBS를 다시 확인한다. 잘못된 마운트에서 Compose를 실행하지 않는다.
server_context() {
    export AWS_REGION=ap-northeast-2 AWS_PAGER="" AWS_RETRY_MODE=standard
    local account volume
    read -r account volume < "$home/target"
    [[ "$account" =~ ^[0-9]{12}$ && "$volume" =~ ^vol-[0-9a-f]{17}$ ]]
    /usr/local/sbin/baton-data check "$volume"
    registry="$account.dkr.ecr.$AWS_REGION.amazonaws.com"
    export BATON_POSTGRES_DATA_DIR=/data/postgres
    export BATON_DATA_NETWORK=baton-data-internal BATON_HTTP_PORT=18080
    export BATON_TLS_DIR=/data/baton-tls/nginx BATON_TLS_PORT=18443 BATON_REDIRECT_PORT=18081
    app_project=baton-app
    data_project=baton-data
    # Compose는 선택하지 않은 서비스의 필수 변수도 해석한다. 이 값으로는 앱을 시작하지 않는다.
    export BATON_FRONTEND_IMAGE="$registry/baton-frontend:not-deployed"
    export BATON_BACKEND_IMAGE="$registry/baton-backend:not-deployed"
    export BATON_DB_PASSWORD=unused BATON_REDIS_PASSWORD=unused BATON_JWT_PRIVATE_KEY=unused
    export BATON_GOOGLE_ENABLED=false BATON_GOOGLE_CLIENT_ID="" BATON_GOOGLE_CLIENT_SECRET=""
    export BATON_KAKAO_ENABLED=false BATON_KAKAO_CLIENT_ID="" BATON_KAKAO_CLIENT_SECRET=""
    export BATON_NAVER_ENABLED=false BATON_NAVER_CLIENT_ID="" BATON_NAVER_CLIENT_SECRET=""
    export BATON_NOTIFICATION_EMAIL_ENABLED=false BATON_NOTIFICATION_EMAIL_SINCE=""
}

# Parameter Store의 지정한 SecureString만 읽는다. 새로 생성한 무작위 32바이트의 16진 표기만 허용한다.
read_secret() {
    local name=$1 value
    value=$(aws ssm get-parameter --name "/baton/prod/$name" --with-decryption --output json |
        jq -er '.Parameter | select(.Type == "SecureString") | .Value')
    [[ "$value" =~ ^[a-f0-9]{64}$ ]] || { echo "$name 형식을 확인하세요." >&2; return 1; }
    export "$name=$value"
}

# SSM의 PKCS#8 DER 개인 키를 Base64 상태로만 전달한다. 원문을 인자나 파일에 쓰지 않는다.
read_signing_key() {
    local key
    key=$(aws ssm get-parameter --name /baton/prod/BATON_JWT_PRIVATE_KEY --with-decryption --output json |
        jq -er '.Parameter | select(.Type == "SecureString") | .Value')
    [[ "$key" =~ ^[A-Za-z0-9+/]{1500,4096}={0,2}$ ]] || { echo "JWT 키 형식을 확인하세요." >&2; return 1; }
    export BATON_JWT_PRIVATE_KEY="$key"
}

# 운영자의 표시 파일만 신뢰한다. 셸에 남은 값과 메일 발송 설정은 가입을 열 수 없다.
read_signup_setting() {
    export BATON_SIGNUP_ENABLED=false
    if [[ -f "${home:?}/enable-signup" && ! -L "$home/enable-signup" ]]; then
        export BATON_SIGNUP_ENABLED=true
    fi
}

# 응답의 이름과 암호화 유형을 확인하고 줄바꿈이나 공백이 든 인증 정보는 거부한다.
social_parameter() {
    local name="/baton/prod/$1"
    aws ssm get-parameter --name "$name" --with-decryption --output json |
        jq -er --arg name "$name" '
            .Parameter | select(.Name == $name and .Type == "SecureString") | .Value
            | select(type == "string" and length > 0 and (test("[[:space:][:cntrl:]]") | not))
        '
}

# 등록된 제공자의 표시 파일이 있을 때만 두 항목을 조회한다. 둘 다 확인되기 전에는 값을 전달하지 않는다.
read_social_settings() {
    local provider=$1 prefix client_id client_secret
    case "$provider" in
        google) prefix=BATON_GOOGLE ;;
        kakao) prefix=BATON_KAKAO ;;
        naver) prefix=BATON_NAVER ;;
        *) return 1 ;;
    esac
    export "${prefix}_ENABLED=false" "${prefix}_CLIENT_ID=" "${prefix}_CLIENT_SECRET="
    local flag="${home:?}/enable-$provider-login"
    [[ -e "$flag" || -L "$flag" ]] || return 0
    [[ -f "$flag" && ! -L "$flag" ]] || return 1
    client_id=$(social_parameter "${prefix}_CLIENT_ID") || return 1
    client_secret=$(social_parameter "${prefix}_CLIENT_SECRET") || return 1
    export "${prefix}_CLIENT_ID=$client_id" "${prefix}_CLIENT_SECRET=$client_secret" "${prefix}_ENABLED=true"
}

# 운영자가 도메인 인증과 웹 연결을 마친 뒤에만 전용 SMTP 설정을 불러온다.
read_mail_settings() {
    export BATON_SES_ENABLED=false BATON_SES_USERNAME="" BATON_SES_PASSWORD=""
    [[ -f "$home/enable-ses" ]] || return 0
    local name value
    for name in BATON_SES_USERNAME BATON_SES_PASSWORD; do
        value=$(aws ssm get-parameter --name "/baton/prod/$name" --with-decryption --output json |
            jq -er '.Parameter | select(.Type == "SecureString") | .Value')
        [[ "$value" =~ ^[A-Za-z0-9+/=]{16,128}$ ]] || { echo "SES 설정 형식을 확인하세요." >&2; return 1; }
        export "$name=$value"
    done
    export BATON_SES_ENABLED=true
}

# 저장한 UTC 시각 한 줄만 읽는다. 잘못된 날짜와 미래 시각은 앱 교체 전에 거부한다.
notification_since() {
    local file="${home:?}/state/notification-email-since"
    [[ -d "$home/state" && ! -L "$home/state" ]] || return 1
    [[ -f "$file" && ! -L "$file" ]] || return 1
    python3 - "$file" <<'PY'
from datetime import datetime, timezone
from pathlib import Path
import sys

try:
    raw = Path(sys.argv[1]).read_bytes()
    fmt = "%Y-%m-%dT%H:%M:%S.%fZ"
    since = datetime.strptime(raw.decode("ascii").strip(), fmt).replace(tzinfo=timezone.utc)
    if raw != (since.strftime(fmt) + "\n").encode() or since > datetime.now(timezone.utc):
        sys.exit(1)
    print(since.strftime(fmt))
except (OSError, ValueError):
    sys.exit(1)
PY
}

# 운영자가 배포와 같은 잠금 아래 최초 시작·일시 중지·재개를 명시한다. 컨테이너는 바꾸지 않는다.
configure_notification_email() (
    umask 077
    local flag="${home:?}/enable-notification-email" saved="$home/state/notification-email-since"
    lock_deployment 360 || return 1
    [[ -d "$home/state" && ! -L "$home/state" && ! -L "$flag" ]] || return 1
    case "${1:-}" in
        stop)
            # 일시 중지하더라도 기준 파일은 보존해 재시도할 알림이 사라지지 않게 한다.
            if [[ -e "$flag" ]]; then
                [[ -f "$flag" ]] && rm -- "$flag" || return 1
            fi
            return 0 ;;
        start|resume)
            [[ -f "$home/enable-ses" && ! -L "$home/enable-ses" ]] || return 1 ;;
        *) return 2 ;;
    esac
    if [[ "$1" == start ]]; then
        [[ ! -e "$flag" && ! -e "$saved" && ! -L "$saved" ]] || return 1
        # 초 단위로 버리면 켜기 직전 같은 초의 알림도 나갈 수 있다.
        (
            set -C
            python3 -c 'from datetime import datetime, timezone
print(datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ"))' > "$saved"
        ) || return 1
    fi
    notification_since >/dev/null || return 1
    # 표시 파일에는 검증된 기준 시각의 사본만 둔다. 한쪽이 바뀌면 배포를 차단한다.
    if [[ -e "$flag" ]]; then
        [[ -f "$flag" ]] && cmp -s "$saved" "$flag" || return 1
    else
        ( set -C; cat "$saved" > "$flag" ) || return 1
    fi
)

# 셸에 남은 값이나 SES 단독 사용은 알림 발송을 켤 수 없다.
read_notification_setting() {
    export BATON_NOTIFICATION_EMAIL_ENABLED=false BATON_NOTIFICATION_EMAIL_SINCE=""
    local flag="${home:?}/enable-notification-email" since
    [[ -e "$flag" || -L "$flag" ]] || return 0
    [[ -f "$flag" && ! -L "$flag" && ${BATON_SES_ENABLED:-false} == true ]] || return 1
    [[ -f "$home/enable-ses" && ! -L "$home/enable-ses" ]] || return 1
    since=$(notification_since) || return 1
    cmp -s "$home/state/notification-email-since" "$flag" || return 1
    export BATON_NOTIFICATION_EMAIL_ENABLED=true BATON_NOTIFICATION_EMAIL_SINCE="$since"
}

# 명시한 프로젝트만 사용한다. HTTPS를 켠 뒤에는 배포와 복귀 모두 같은 부가 설정을 적용한다.
app() (
    local files=(-f "${bundle:?}/docker/compose.app.yml")
    if [[ -n ${home:-} && -e "$home/enable-https" ]]; then
        [[ -f "$home/enable-https" && ! -L "$home/enable-https" ]] || return 1
        export BATON_HTTPS_DIR="$bundle/scripts/https"
        GOOGLE_SITE_VERIFICATION=$(cat "$home/state/google-site-verification") || return 1
        [[ "$GOOGLE_SITE_VERIFICATION" =~ ^[A-Za-z0-9_-]{20,128}$ ]] || return 1
        export GOOGLE_SITE_VERIFICATION
        files+=(-f "$BATON_HTTPS_DIR/compose.yml")
        local naver="$home/state/naver-site-verification"
        if [[ -e $naver || -L $naver ]]; then
            [[ -f $naver && ! -L $naver ]] || return 1
            NAVER_SITE_VERIFICATION=$(cat "$naver") || return 1
            [[ "$NAVER_SITE_VERIFICATION" =~ ^[A-Za-z0-9_-]{20,128}$ ]] || return 1
            export NAVER_SITE_VERIFICATION
            files+=(-f "$BATON_HTTPS_DIR/search.yml")
        fi
        if [[ -e $home/enable-public-web ]]; then
            [[ -f $home/enable-public-web && ! -L $home/enable-public-web && -f $naver ]] || return 1
            files+=(-f "$BATON_HTTPS_DIR/public.yml")
        fi
    elif [[ -n ${home:-} && -e $home/enable-public-web ]]; then
        return 1
    fi
    if [[ -n ${home:-} && ( -e $home/state/jobs || -L $home/state/jobs ) ]]; then
        export BATON_JOBS_DIR="$home/state/jobs"
        [[ -d $BATON_JOBS_DIR && ! -L $BATON_JOBS_DIR &&
            -f $BATON_JOBS_DIR/owner && ! -L $BATON_JOBS_DIR/owner ]] || return 1
        files+=(-f "$bundle/scripts/bluegreen/jobs.yml")
    fi
    docker compose --env-file /dev/null -p "$app_project" "${files[@]}" "$@"
)

# 데이터 서비스 수명은 앱과 분리한다.
data() {
    docker compose --env-file /dev/null -p "$data_project" -f "${bundle:?}/docker/compose.data.yml" "$@"
}

# 첫 설치에만 실행한다. 기존 PostgreSQL이나 Redis를 교체하지 않는다.
start_base() {
    data up -d --no-recreate --wait --wait-timeout 150
    app up -d --no-deps --no-recreate --wait --wait-timeout 60 nginx
    app exec -T nginx nginx -t
}
