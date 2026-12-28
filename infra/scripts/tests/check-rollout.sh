#!/bin/bash
# 로컬 전용 통합 시험. 기존 프로젝트·볼륨·이미지 태그를 사용하거나 정리하지 않는다.
set -euo pipefail
bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
# shellcheck source=../runtime.sh
source "$bundle/scripts/runtime.sh"
# shellcheck source=../deploy.sh
source "$bundle/scripts/deploy.sh"

[[ $# == 2 || $# == 3 ]] || {
    echo "사용법: bash check-rollout.sh <backend-image> <frontend-image> [가입 설정 도입 전 backend-image]" >&2
    exit 2
}
docker image inspect "$@" >/dev/null
[[ ${DOCKER_HOST:-unix://} == unix://* && $(docker context inspect --format '{{.Endpoints.docker.Host}}') == unix://* ]] ||
    { echo '로컬 Docker 소켓이 필요합니다.' >&2; exit 2; }
root=$(mktemp -d /tmp/baton-cd.XXXXXXXX)
home="$root"
tag="baton-cd-$(openssl rand -hex 6)"
app_project="$tag-app"
data_project="$tag-data"
registry="$tag"
state="$root/state"
export BATON_POSTGRES_DATA_DIR="$root/postgres" BATON_DATA_NETWORK="$tag-internal"
BATON_HTTP_PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
export BATON_HTTP_PORT
mkdir "$state" "$BATON_POSTGRES_DATA_DIR"
# 임시 구성에서만 SMTP 호스트를 컨테이너 자신으로 고정한다. 운영 주소로 나가는 메일은 없다.
cp -R "$bundle/docker" "$bundle/nginx" "$root/"
awk '{print} /^  backend:$/ {print "    extra_hosts: [\"email-smtp.ap-northeast-2.amazonaws.com:127.0.0.1\"]"}' \
    "$bundle/docker/compose.app.yml" > "$root/docker/compose.app.yml"
grep -q 'email-smtp.ap-northeast-2.amazonaws.com:127.0.0.1' "$root/docker/compose.app.yml"
source_bundle=$bundle
bundle=$root
for key in BATON_POSTGRES_ADMIN_PASSWORD BATON_DB_PASSWORD BATON_REDIS_PASSWORD; do
    export "$key=$(openssl rand -hex 32)"
done
# 이 리허설에서만 쓸 키를 메모리에서 만든다.
BATON_JWT_PRIVATE_KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null |
    openssl pkcs8 -topk8 -nocrypt -outform DER | openssl base64 -A)
export BATON_JWT_PRIVATE_KEY
export BATON_BACKEND_IMAGE="$1" BATON_FRONTEND_IMAGE="$2"
# 실제 메일을 보내지 않는다. 셸에 남은 가입 허용 값도 표시 파일이 없으면 무시해야 한다.
export BATON_SES_ENABLED=false BATON_SES_USERNAME="" BATON_SES_PASSWORD="" BATON_SIGNUP_ENABLED=true
a=$(openssl rand -hex 20)
b=$(openssl rand -hex 20)
bad=$(openssl rand -hex 20)
legacy=$(openssl rand -hex 20)

# 방금 만든 두 프로젝트가 종료된 경우에만 해당 임시 디렉터리를 지운다.
cleanup() {
    app down --timeout 15 >/dev/null 2>&1 || return 1
    data down --timeout 30 >/dev/null 2>&1 || return 1
    docker image rm "$registry/baton-backend:$a" "$registry/baton-frontend:$a" \
        "$registry/baton-frontend:$b" "$registry/baton-backend:$bad" >/dev/null 2>&1 || true
    docker image rm "$registry/baton-backend:$legacy" >/dev/null 2>&1 || true
    [[ "$root" =~ ^/tmp/baton-cd\.[a-zA-Z0-9]{8}$ ]] && rm -rf -- "$root"
}
trap cleanup EXIT

# AWS에서 이미지를 가져오는 한 단계만 로컬 태그 확인으로 대체한다.
fetch_image() {
    docker image inspect "$1" >/dev/null 2>&1
}

# SSM에 접속하지 않고 시험용 값만 전달한다. 인증 주소는 따라가지 않는다.
social_parameter() {
    case "$1" in
        BATON_GOOGLE_CLIENT_ID) printf 'local-client' ;;
        BATON_GOOGLE_CLIENT_SECRET) printf 'test-only' ;;
        BATON_KAKAO_CLIENT_ID) printf 'local-kakao' ;;
        BATON_KAKAO_CLIENT_SECRET) printf 'kakao-test-only' ;;
        BATON_NAVER_CLIENT_ID) printf 'local-naver' ;;
        BATON_NAVER_CLIENT_SECRET) printf 'naver-test-only' ;;
        *) return 1 ;;
    esac
}

# 로컬 Nginx와 백엔드를 거쳐 시작 API만 확인한다. 인가 URL과 CSRF 정보는 출력하지 않는다.
check_social_login() {
    python3 - "$BATON_HTTP_PORT" "$1" "$2" <<'PY'
from http.client import HTTPConnection
from http.cookies import SimpleCookie
from urllib.parse import urlsplit
import json
import sys

provider = sys.argv[2]
host = {"google": "accounts.google.com", "kakao": "kauth.kakao.com", "naver": "nid.naver.com"}[provider]
client = HTTPConnection("127.0.0.1", int(sys.argv[1]), timeout=5)
client.request("GET", "/api/v1/auth/csrf")
response = client.getresponse()
assert response.status == 200
csrf = json.load(response)
cookie = SimpleCookie(response.getheader("Set-Cookie"))["__Host-baton-csrf"]
client.request("POST", f"/api/v1/auth/social/{provider}/start", body="{}", headers={
    "Content-Type": "application/json", "Cookie": f"{cookie.key}={cookie.value}",
    csrf["header"]: csrf["token"]
})
response = client.getresponse()
if sys.argv[3] == "true":
    assert response.status == 200 and "__Host-baton-social=" in response.getheader("Set-Cookie", "")
    assert urlsplit(json.load(response)["authorizationUrl"]).hostname == host
else:
    assert response.status == 404 and json.load(response)["code"] == "AUTH_SOCIAL_UNAVAILABLE"
client.close()
PY
}

# ID와 시작 시각을 함께 대조해 재생성과 재시작을 모두 감지한다.
identity() {
    docker inspect --format '{{.Id}} {{.State.StartedAt}}' "$("$1" ps -q "$2")"
}

# 격리된 DB에서만 실제 가입 요청을 보낸다. 닫을 때는 방금 가입한 주소도 403이어야 한다.
check_signup() {
    local expected=$1 base="http://127.0.0.1:$BATON_HTTP_PORT" page button body result
    [[ "$BATON_SIGNUP_ENABLED" == "$expected" ]]
    page=$(curl -fsS --max-time 10 "$base/auth?mode=signup")
    # 닫힌 화면의 auth-submit은 로그인 링크다. 실제 가입 버튼을 문구와 submit 타입으로 찾는다.
    button=$(grep -Eo '<button[^>]*type="submit"[^>]*>이메일로 가입하기' <<<"$page")
    body=$(printf '{"email":"%s@example.invalid","password":"test-only-password","role":"OWNER","agreedTerms":[
        {"type":"SERVICE_TERMS","version":"0.1"},{"type":"PRIVACY_POLICY","version":"0.1"}]}' "$tag")
    result=$(curl -sS --max-time 10 -H 'Content-Type: application/json' -w '\n%{http_code}' \
        --data "$body" "$base/api/v1/accounts")
    if [[ "$expected" == true ]]; then
        [[ "$button" != *disabled* && "$page" != *'회원가입은 준비 중이에요.'* && "${result##*$'\n'}" == 201 ]]
        jq -e '.id != null' <<<"${result%$'\n'*}" >/dev/null
    else
        [[ "$button" == *disabled* && "$page" == *'회원가입은 준비 중이에요.'* && "${result##*$'\n'}" == 403 ]]
        jq -e '.code == "ACCOUNT_SIGNUP_DISABLED"' <<<"${result%$'\n'*}" >/dev/null
    fi
    echo "가입 화면과 API 일치 확인 ($expected)"
}

docker tag "$1" "$registry/baton-backend:$a"
docker tag "$2" "$registry/baton-frontend:$a"
docker tag "$2" "$registry/baton-frontend:$b"
# 스스로는 healthy인 웹 이미지를 API 자리에 놓아 Nginx 검사가 실패해야 하는 상황을 만든다.
docker tag "$2" "$registry/baton-backend:$bad"
docker run --rm --network none --pull never --read-only --tmpfs /tmp \
    --mount "type=bind,src=$source_bundle/scripts/runtime.sh,dst=/runtime.sh,readonly" \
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
check_signup false

# 같은 이미지라도 가입 설정을 바꾸면 각 앱을 따로 재배포해 반영할 수 있어야 한다.
touch "$home/enable-signup"
rollout backend "$a"
back=$(identity app backend)
rollout frontend "$b"
[[ "$back" == "$(identity app backend)" ]]
check_signup true

# 닫는 도중 배포가 실패해도 이전 이미지가 새 설정(false)으로 복귀해야 한다.
rm "$home/enable-signup"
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
rollout frontend "$b"
check_signup false
[[ "$(cat "$state/frontend")" == "$b $a" ]]
[[ "$pg" == "$(identity data postgres)" && "$redis" == "$(identity data redis)" ]]
[[ "$(data exec -T redis redis-cli GET rehearsal:marker)" == retained ]]
echo "독립 교체, 같은 버전 재실행, 실패 복귀, PostgreSQL·Redis·Nginx 유지 확인"

# 인증 메일을 켠 상태에서도 알림은 별도 표시와 올바른 UTC 시각이 있어야 실행된다.
export BATON_SES_ENABLED=true BATON_SES_USERNAME=local-only BATON_SES_PASSWORD=local-only
touch "$home/enable-ses" "$home/enable-notification-email"
back=$(identity app backend)
if rollout backend "$a"; then exit 1; fi
[[ "$back" == "$(identity app backend)" ]]
printf '2026-01-01T00:00:00.000000Z\n' > "$state/notification-email-since"
cp "$state/notification-email-since" "$home/enable-notification-email"
rollout backend "$a"
[[ "$BATON_NOTIFICATION_EMAIL_ENABLED" == true ]]
[[ "$BATON_NOTIFICATION_EMAIL_SINCE" == '2026-01-01T00:00:00.000000Z' ]]
check_signup false
back=$(identity app backend)
rollout backend "$a"
[[ "$back" == "$(identity app backend)" ]]

# 중지 요청과 이미지 교체 실패가 겹쳐도 마지막 정상 버전에 꺼진 설정을 적용한다.
rm "$home/enable-notification-email"
if rollout backend "$bad"; then exit 1; fi
verify_image backend "$registry/baton-backend:$a"
[[ "$BATON_NOTIFICATION_EMAIL_ENABLED" == false && -z "$BATON_NOTIFICATION_EMAIL_SINCE" ]]
[[ "$BATON_SES_ENABLED" == true && "$front" == "$(identity app frontend)" ]]
[[ "$pg" == "$(identity data postgres)" && "$redis" == "$(identity data redis)" && "$proxy" == "$(identity app nginx)" ]]
probe backend
echo "알림 설정 누락 시 교체 차단, 동일 버전 활성화·유지, 중지 시 복귀와 인증 메일 설정 유지 확인"
export BATON_SES_ENABLED=false BATON_SES_USERNAME="" BATON_SES_PASSWORD=""
rm "$home/enable-ses"

# 같은 이미지에서 세 제공자를 독립적으로 켜고 끈다. 신규 가입은 계속 닫혀 있다.
check_social_login google false
check_social_login kakao false
check_social_login naver false
touch "$home/enable-google-login"
rollout backend "$a"
check_social_login google true
check_social_login kakao false
touch "$home/enable-kakao-login"
rollout backend "$a"
check_social_login google true
check_social_login kakao true
check_social_login naver false
touch "$home/enable-naver-login"
rollout backend "$a"
check_social_login google true
check_social_login kakao true
check_social_login naver true
check_signup false
rm "$home/enable-google-login"
rollout backend "$a"
check_social_login google false
check_social_login kakao true

rm "$home/enable-kakao-login"
rollout backend "$a"
check_social_login google false
check_social_login kakao false
check_social_login naver true

# 네이버를 끄는 도중 실패하면 직전 정상 이미지에도 꺼진 설정을 적용한다.
rm "$home/enable-naver-login"
if rollout backend "$bad"; then exit 1; fi
verify_image backend "$registry/baton-backend:$a"
check_social_login google false
check_social_login kakao false
check_social_login naver false
[[ "$front" == "$(identity app frontend)" && "$proxy" == "$(identity app nginx)" ]]
[[ "$pg" == "$(identity data postgres)" && "$redis" == "$(identity data redis)" ]]
echo "구글·카카오·네이버 독립 활성화와 배포 실패 복귀 후 비활성 유지 확인"

# 가입 설정을 지원하지 않는 버전이 마지막 정상 이미지였던 최초 전환 상황을 재현한다.
if [[ $# == 3 ]]; then
    docker tag "$3" "$registry/baton-backend:$legacy"
    record_success "$state/backend" "$legacy" -
    if rollout backend "$bad"; then exit 1; fi
    stopped=$(app ps -a -q backend)
    [[ "$(docker inspect --format '{{.Config.Image}} {{.State.Running}}' "$stopped")" == "$registry/baton-backend:$legacy false" ]]
    [[ "$(cat "$state/backend")" == "$legacy -" ]]
    probe frontend
    echo "가입 중단을 무시하는 구버전 복귀 거부 확인"
fi
