#!/bin/bash
# SSM 전용 문서가 앱 이름과 커밋 SHA를 전달한다. 서버에서 내려받은 이미지를 빌드하지 않는다.
set -euo pipefail
umask 077
# 중첩된 셸 함수에서도 호출자의 폴더를 사용하지 않도록 로드한 배포 도구의 위치를 고정한다.
deployment_scripts=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)

# 이미지 다운로드에 실패해도 실행 중인 앱은 그대로 둔다.
fetch_image() {
    timeout 120 docker pull "$1" >/dev/null
}

# 지정한 공개 설정만 조회한다. SMTP 비밀번호를 비롯한 나머지 환경변수는 가져오지 않는다.
verify_setting() {
    local id=$1 key=$2 expected=$3 actual format
    format='{{range .Config.Env}}{{if eq (index (split . "=") 0) "'"$key"'"}}{{.}}{{end}}{{end}}'
    actual=$(docker inspect --format "$format" "$id") || return 1
    [[ "$actual" == "$key=$expected" ]]
}

# 이미지와 상태, 실제 컨테이너에 적용된 공개 기능 설정만 확인한다.
verify_image() {
    local service=$1 image=$2 id
    id=$(app ps -q "$service") || return 1
    verify_container "$service" "$image" "$id"
}

# 단일 서비스와 색상 슬롯이 같은 기준으로 이미지와 공개 설정을 검증한다.
verify_container() {
    local service=$1 image=$2 id=$3 expected actual
    [[ -n "$id" ]] || return 1
    expected=$(docker image inspect --format '{{.Id}}' "$image") || return 1
    actual=$(docker inspect --format '{{.Image}} {{.State.Health.Status}} {{.Config.Image}}' "$id") || return 1
    [[ "$actual" == "$expected healthy $image" ]] || return 1
    verify_setting "$id" BATON_SIGNUP_ENABLED "${BATON_SIGNUP_ENABLED:?}" || return 1
    if [[ "$service" == backend ]]; then
        verify_setting "$id" BATON_GOOGLE_ENABLED "${BATON_GOOGLE_ENABLED:?}" || return 1
        verify_setting "$id" BATON_KAKAO_ENABLED "${BATON_KAKAO_ENABLED:?}" || return 1
        verify_setting "$id" BATON_NAVER_ENABLED "${BATON_NAVER_ENABLED:?}" || return 1
        verify_setting "$id" BATON_SES_ENABLED "${BATON_SES_ENABLED:?}" || return 1
        verify_setting "$id" BATON_NOTIFICATION_EMAIL_ENABLED "${BATON_NOTIFICATION_EMAIL_ENABLED:?}" || return 1
        verify_setting "$id" BATON_NOTIFICATION_EMAIL_SINCE "${BATON_NOTIFICATION_EMAIL_SINCE?}" || return 1
    fi
}

# 메일 주소 형식, 암호와 약관이 모두 유효하지 않아 가입이 열려 있어도 저장될 수 없는 요청이다.
# 환경변수만 전달되고 구버전 API가 가입을 계속 받는 경우도 배포 성공으로 판정하지 않는다.
probe_signup() {
    local base="http://127.0.0.1:$BATON_HTTP_PORT" body status=403 code=ACCOUNT_SIGNUP_DISABLED
    local client=(curl)
    if [[ -n ${2:-} ]]; then
        base=http://127.0.0.1:8080
        client=(docker exec "$2" curl)
    fi
    if [[ "$1" == true ]]; then
        status=400
        code=REQUEST_INVALID
    fi
    body=$("${client[@]}" -sS --max-time 4 -H 'Content-Type: application/json' -w '\n%{http_code}' \
        --data '{"email":"invalid","password":"","role":"OWNER","agreedTerms":[]}' \
        "$base/api/v1/accounts") || return 1
    [[ "${body##*$'\n'}" == "$status" ]] || return 1
    # 가입이 열렸다면 단순 본문 오류가 아니라 가입 서비스의 이메일 형식 검사까지 도달해야 한다.
    jq -e --arg code "$code" '
        .code == $code and .instance == "/api/v1/accounts" and
        ($code != "REQUEST_INVALID" or any(.errors[]?; .field == "email" and .code == "EMAIL"))
    ' <<<"${body%$'\n'*}" >/dev/null 2>&1
}

# 실제 Nginx 경유 응답을 검사한다. 로그인 없이 읽는 업무 API가 없는 동안 로그인하지 않은 요청의 401로 확인한다.
probe() {
    local base="http://127.0.0.1:$BATON_HTTP_PORT" code body
    local path=/api/v1/infrastructure-check
    if [[ "$1" == frontend ]]; then
        code=$(curl -sS --max-time 4 -o /dev/null -w '%{http_code}' "$base/") || return 1
        [[ "$code" == 200 ]] || return 1
        code=$(curl -sS --max-time 4 -o /dev/null -w '%{http_code}' "$base/brand/google.svg") || return 1
        [[ "$code" == 200 ]]
    else
        body=$(curl -sS --max-time 4 -H 'Accept: application/json' -w '\n%{http_code}' "$base$path") || return 1
        code=${body##*$'\n'}
        body=${body%$'\n'*}
        # 공통 오류 형식의 code와 원래 경로까지 대조한다. 복귀할 때도 이 검사를 쓰므로
        # 공통 오류 형식 이전 이미지의 Spring 기본 404도 받아들인다.
        # 그 이미지로 복귀할 일이 없어지면 404 분기를 check-stack.sh의 것과 함께 지운다.
        case "$code" in
            401) jq -e --arg path "$path" \
                '.status == 401 and .code == "AUTH_LOGIN_REQUIRED" and .instance == $path' <<<"$body" ;;
            404) jq -e --arg path "$path" '.status == 404 and .path == $path' <<<"$body" ;;
            *) false ;;
        esac >/dev/null 2>&1 || return 1
        code=$(curl -sS --max-time 4 -o /dev/null -w '%{http_code}' "$base/actuator/health") || return 1
        [[ "$code" == 404 ]] || return 1
        probe_signup "$BATON_SIGNUP_ENABLED"
    fi
}

# 전환 전에는 기존 검사만 실행하고 전환 후에는 배포와 복귀에 같은 TLS 검사를 적용한다.
probe_deployment() {
    probe "$1" || return 1
    if [[ -n ${home:-} && -e "$home/enable-https" ]]; then
        bash "$bundle/scripts/https/probe.sh" "$1" "$home/state/google-site-verification"
    fi
}

# 실패 경로에서도 모든 명령의 결과를 명시적으로 판정한다. 다른 앱과 데이터는 건드리지 않는다.
activate() {
    local service=$1 image=$2 attempt
    if [[ "$service" == backend ]]; then
        export BATON_BACKEND_IMAGE="$image"
    else
        export BATON_FRONTEND_IMAGE="$image"
    fi
    app up -d --no-deps --pull never --wait --wait-timeout 120 "$service" || return 1
    verify_image "$service" "$image" || return 1
    # Docker DNS에서 이전 주소가 사라질 때까지 재시도한다.
    for ((attempt=1; attempt<=6; attempt++)); do
        if probe_deployment "$service"; then
            verify_image "$service" "$image" || return 1
            return 0
        fi
        sleep 2
    done
    return 1
}

# 새 백엔드만 검사한다. DB는 복귀 시에도 새 스키마를 유지하므로 이전 앱의 목록과 대조하지 않는다.
verify_migrations() {
    python3 -I -B "$deployment_scripts/migrations/verify.py" "$1" "$app_project" "$data_project" "${2:-backend}"
}

# 두 버전을 한 파일에 원자적으로 저장한다. 같은 SHA의 재실행 시 직전 버전을 잃지 않는다.
record_success() {
    local file=$1 current=$2 previous=$3 tmp
    tmp=$(mktemp "$file.XXXXXX") || return 1
    printf '%s %s\n' "$current" "$previous" > "$tmp" || return 1
    mv -f "$tmp" "$file"
}

# 잠금을 잡은 채 마지막 정상 이미지까지 준비한다. 복귀하더라도 새 버전의 CD는 실패해야 한다.
rollout() {
    local service=$1 sha=$2 file="$state/$1" repo="$registry/baton-$1"
    local current=- previous=- extra
    # 배포 잠금 안에서 한 번만 읽는다. 같은 SHA의 재배포와 자동 복귀에도 이 값을 쓴다.
    read_signup_setting
    if [[ "$service" == backend ]]; then
        read_social_settings google || {
            echo "구글 로그인 설정을 확인하세요. 앱을 교체하지 않았습니다." >&2
            return 1
        }
        read_social_settings kakao || {
            echo "카카오 로그인 설정을 확인하세요. 앱을 교체하지 않았습니다." >&2
            return 1
        }
        read_social_settings naver || {
            echo "네이버 로그인 설정을 확인하세요. 앱을 교체하지 않았습니다." >&2
            return 1
        }
        read_notification_setting || {
            echo "알림 발송 설정과 최초 가동 시각을 확인하세요. 앱을 교체하지 않았습니다." >&2
            return 1
        }
    fi
    if [[ -e "$state/bluegreen.json" || -L "$state/bluegreen.json" ]]; then
        [[ "$service" == backend ]] || return 1
        source "$bundle/scripts/bluegreen/backend.sh"
        rollout_backend "$sha"
        return $?
    fi
    if [[ -f "$file" ]]; then
        read -r current previous extra < "$file" || return 1
        [[ "$current" =~ ^[0-9a-f]{40}$ && -z "$extra" ]] || return 1
        [[ "$previous" == - || "$previous" =~ ^[0-9a-f]{40}$ ]] || return 1
        if ! docker image inspect "$repo:$current" >/dev/null 2>&1; then
            fetch_image "$repo:$current" || return 1
        fi
    fi
    fetch_image "$repo:$sha" || return 1
    # 같은 SHA의 재배포도 검증한다. 이력 확인과 정상 버전 기록 사이에 잠금을 풀지 않는다.
    if activate "$service" "$repo:$sha" && { [[ "$service" != backend ]] || verify_migrations "$sha"; }; then
        if [[ "$current" == "$sha" ]] || record_success "$file" "$sha" "$current"; then
            echo "$service 배포 검증 성공 $sha"
            return 0
        fi
    fi
    if [[ "$current" == - ]]; then
        echo "$service 첫 배포 실패. 이전 정상 버전이 없어 해당 앱만 중지합니다." >&2
        app stop "$service" || return 1
    elif activate "$service" "$repo:$current"; then
        echo "$service 배포 실패. 이전 정상 버전 복귀 확인 $current" >&2
    else
        echo "$service 배포와 복귀 모두 실패. 운영자 확인이 필요합니다." >&2
        # 구버전이 가입을 계속 받는다고 확인된 경우에만 멈춘다. 단순 통신 장애와 구분한다.
        if [[ "$service" == backend && "$BATON_SIGNUP_ENABLED" == false ]] && probe_signup true; then
            echo "복귀한 API가 가입 중단 설정을 무시해 백엔드를 중지합니다." >&2
            app stop backend || return 1
        fi
    fi
    return 1
}

# 앱 배포에서는 PostgreSQL 관리자 비밀번호를 가져오지 않는다.
main() {
    [[ $# == 2 && ( $1 == backend || $1 == frontend ) && $2 =~ ^[0-9a-f]{40}$ ]] || exit 2
    export PATH=/usr/local/bin:/usr/bin:/bin:/snap/bin
    home=/opt/baton
    state="$home/state"
    bundle=$(cd "$(dirname "$0")/.." && pwd -P)
    # shellcheck source=runtime.sh
    source "$bundle/scripts/runtime.sh"
    lock_deployment 360
    if [[ $1 != backend || ! -f $state/bluegreen.json || -L $state/bluegreen.json ]]; then
        require_legacy_routes
    fi
    [[ "$bundle" == "$(readlink -f "$home/current")" ]]
    server_context
    # ECR 인증 정보는 배포 중에만 root 전용 메모리 디렉터리에 둔다.
    DOCKER_CONFIG=$(mktemp -d /run/baton-ecr.XXXXXXXX)
    export DOCKER_CONFIG
    trap 'rm -f "$DOCKER_CONFIG/config.json"; rmdir "$DOCKER_CONFIG"' EXIT
    aws ecr get-login-password | docker login --username AWS --password-stdin "$registry" >/dev/null
    if [[ $1 == backend ]]; then
        read_secret BATON_DB_PASSWORD
        read_secret BATON_REDIS_PASSWORD
        read_signing_key
        read_mail_settings
    fi
    rollout "$1" "$2"
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    main "$@"
fi
