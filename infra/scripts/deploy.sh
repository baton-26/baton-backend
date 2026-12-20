#!/bin/bash
# SSM 전용 문서가 앱 이름과 커밋 SHA를 전달한다. 서버에서 내려받은 이미지를 빌드하지 않는다.
set -euo pipefail
umask 077

# 이미지 다운로드에 실패해도 실행 중인 앱은 그대로 둔다.
fetch_image() {
    timeout 120 docker pull "$1" >/dev/null
}

# 바뀐 컨테이너의 이미지와 Docker 상태 검사를 모두 확인한다.
verify_image() {
    local service=$1 image=$2 id expected actual
    id=$(app ps -q "$service") || return 1
    [[ -n "$id" ]] || return 1
    expected=$(docker image inspect --format '{{.Id}}' "$image") || return 1
    actual=$(docker inspect --format '{{.Image}} {{.State.Health.Status}} {{.Config.Image}}' "$id") || return 1
    [[ "$actual" == "$expected healthy $image" ]]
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
        [[ "$code" == 404 ]]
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
    if [[ -f "$file" ]]; then
        read -r current previous extra < "$file" || return 1
        [[ "$current" =~ ^[0-9a-f]{40}$ && -z "$extra" ]] || return 1
        [[ "$previous" == - || "$previous" =~ ^[0-9a-f]{40}$ ]] || return 1
        if ! docker image inspect "$repo:$current" >/dev/null 2>&1; then
            fetch_image "$repo:$current" || return 1
        fi
    fi
    fetch_image "$repo:$sha" || return 1
    if activate "$service" "$repo:$sha"; then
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
