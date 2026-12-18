#!/bin/bash
# 로컬 전용 통합 시험. 기존 프로젝트·볼륨·이미지 태그를 사용하거나 정리하지 않는다.
set -euo pipefail
bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
# shellcheck source=../runtime.sh
source "$bundle/scripts/runtime.sh"
# shellcheck source=../deploy.sh
source "$bundle/scripts/deploy.sh"

[[ $# == 2 ]] || { echo "사용법: bash check-rollout.sh <backend-image> <frontend-image>" >&2; exit 2; }
docker image inspect "$1" "$2" >/dev/null
root=$(mktemp -d /tmp/baton-cd.XXXXXXXX)
tag="baton-cd-$(openssl rand -hex 6)"
app_project="$tag-app"
data_project="$tag-data"
registry="$tag"
state="$root/state"
export BATON_POSTGRES_DATA_DIR="$root/postgres" BATON_DATA_NETWORK="$tag-internal"
BATON_HTTP_PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
export BATON_HTTP_PORT
mkdir "$state" "$BATON_POSTGRES_DATA_DIR"
for key in BATON_POSTGRES_ADMIN_PASSWORD BATON_DB_PASSWORD BATON_REDIS_PASSWORD; do
    export "$key=$(openssl rand -hex 32)"
done
# 이 리허설에서만 쓸 키를 메모리에서 만든다.
BATON_JWT_PRIVATE_KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null |
    openssl pkcs8 -topk8 -nocrypt -outform DER | openssl base64 -A)
export BATON_JWT_PRIVATE_KEY
export BATON_BACKEND_IMAGE="$1" BATON_FRONTEND_IMAGE="$2"
a=$(openssl rand -hex 20)
b=$(openssl rand -hex 20)
bad=$(openssl rand -hex 20)

# 방금 만든 두 프로젝트가 종료된 경우에만 해당 임시 디렉터리를 지운다.
cleanup() {
    app down --timeout 15 >/dev/null 2>&1 || return 1
    data down --timeout 30 >/dev/null 2>&1 || return 1
    docker image rm "$registry/baton-backend:$a" "$registry/baton-frontend:$a" \
        "$registry/baton-frontend:$b" "$registry/baton-backend:$bad" >/dev/null 2>&1 || true
    [[ "$root" =~ ^/tmp/baton-cd\.[a-zA-Z0-9]{8}$ ]] && rm -rf -- "$root"
}
trap cleanup EXIT

# AWS에서 이미지를 가져오는 한 단계만 로컬 태그 확인으로 대체한다.
fetch_image() {
    docker image inspect "$1" >/dev/null 2>&1
}

# ID와 시작 시각을 함께 대조해 재생성과 재시작을 모두 감지한다.
identity() {
    docker inspect --format '{{.Id}} {{.State.StartedAt}}' "$("$1" ps -q "$2")"
}

docker tag "$1" "$registry/baton-backend:$a"
docker tag "$2" "$registry/baton-frontend:$a"
docker tag "$2" "$registry/baton-frontend:$b"
# 스스로는 healthy인 웹 이미지를 API 자리에 놓아 Nginx 검사가 실패해야 하는 상황을 만든다.
docker tag "$2" "$registry/baton-backend:$bad"
docker run --rm --network none --pull never --read-only --tmpfs /tmp \
    --mount "type=bind,src=$bundle/scripts/runtime.sh,dst=/runtime.sh,readonly" \
    --entrypoint /bin/bash "$1" -ec '
        source /runtime.sh
        home=/tmp
        lock_deployment 0
        if (lock_deployment 0); then exit 1; fi
        echo "동시 배포 거부 확인"
    '
start_base
pg=$(identity data postgres)
redis=$(identity data redis)
proxy=$(identity app nginx)
[[ "$(data exec -T redis redis-cli SET rehearsal:marker retained)" == OK ]]
# 처음 설치한 버전이 실패하면 정상 이력을 만들지 않고 새 컨테이너만 중지한다.
if rollout backend "$bad"; then exit 1; fi
running=$(app ps --status running -q backend)
[[ ! -f "$state/backend" && -z "$running" ]]
echo "첫 배포 실패 시 단독 중지 확인"
rollout backend "$a"
back=$(identity app backend)
rollout frontend "$a"
rollout frontend "$b"
rollout frontend "$b"
[[ "$(cat "$state/frontend")" == "$b $a" ]]
[[ "$back" == "$(identity app backend)" ]]
front=$(identity app frontend)
if rollout backend "$bad"; then
    echo "응답이 잘못된 배포가 성공했습니다." >&2
    exit 1
fi
verify_image backend "$registry/baton-backend:$a"
probe backend
probe frontend
[[ "$(cat "$state/backend")" == "$a -" ]]
[[ "$front" == "$(identity app frontend)" && "$proxy" == "$(identity app nginx)" ]]
[[ "$pg" == "$(identity data postgres)" && "$redis" == "$(identity data redis)" ]]
[[ "$(data exec -T redis redis-cli GET rehearsal:marker)" == retained ]]
echo "독립 교체, 같은 버전 재실행, 실패 복귀, PostgreSQL·Redis·Nginx 유지 확인"
