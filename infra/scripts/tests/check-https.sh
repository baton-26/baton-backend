#!/bin/bash
# 새 프로젝트와 임시 CA를 사용한다. 실제 DNS, SES, 회원 데이터에 접근하지 않는다.
set -euo pipefail
[[ $# == 2 ]] || { echo "check-https.sh <backend-image> <frontend-image>" >&2; exit 2; }
cd "$(dirname "$0")/../../.."
source infra/scripts/https/certificate.sh
source infra/scripts/https/site.sh
root=$(mktemp -d /tmp/baton-https.XXXXXXXX)
home=$root
app_project=baton-tls-$(openssl rand -hex 6)
data_project=$app_project-data
export BATON_POSTGRES_DATA_DIR=$root/postgres BATON_TLS_DIR=$root/nginx
export BATON_DATA_NETWORK=$data_project-internal
export BATON_BACKEND_IMAGE=$1 BATON_FRONTEND_IMAGE=$2
export BATON_SES_ENABLED=false BATON_SIGNUP_ENABLED=true
export CURL_CA_BUNDLE=$root/ca.crt SSL_CERT_FILE=$root/ca.crt
read -r BATON_TLS_PORT BATON_HTTP_PORT BATON_REDIRECT_PORT < <(python3 -c '
import socket
sockets = [socket.socket() for _ in range(3)]
for s in sockets: s.bind(("127.0.0.1", 0))
print(*(s.getsockname()[1] for s in sockets))')
export BATON_TLS_PORT BATON_HTTP_PORT BATON_REDIRECT_PORT
for name in BATON_POSTGRES_ADMIN_PASSWORD BATON_DB_PASSWORD BATON_REDIS_PASSWORD; do
    export "$name=$(openssl rand -hex 32)"
done
BATON_JWT_PRIVATE_KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null |
    openssl pkcs8 -topk8 -nocrypt -outform DER | openssl base64 -A)
export BATON_JWT_PRIVATE_KEY

# 임시 프로젝트의 컨테이너가 완전히 내려간 뒤에만 테스트 데이터를 삭제한다.
cleanup() {
    app down --timeout 10 >/dev/null || return 1
    data down --timeout 15 >/dev/null || return 1
    if [[ $root =~ ^/tmp/baton-https[.][a-zA-Z0-9]{8}$ ]]; then rm -rf -- "$root"; fi
}
trap cleanup EXIT
trap 'echo "HTTPS 검사 실패 (행 $LINENO)" >&2' ERR
mkdir "$root/postgres" "$root/state" "$root/nginx"
echo local-https-verify-google-123456 > "$root/state/google-site-verification"
openssl req -new -newkey rsa:2048 -nodes -x509 -days 2 -subj '/CN=Baton Test CA' \
    -addext basicConstraints=critical,CA:TRUE -keyout "$root/ca.key" -out "$root/ca.crt" 2>/dev/null

# 두 주소를 인증하는 단기 서버 키를 만든다. 외부에서 읽을 수 없는 임시 루트 안에서만 사용한다.
test_pair() {
    local folder=$root/$1
    mkdir -m 755 "$folder"
    openssl req -new -newkey rsa:2048 -nodes -subj '/CN=www.baton26.kr' \
        -keyout "$folder/privkey.pem" -out "$root/server.csr" 2>/dev/null
    openssl x509 -req -in "$root/server.csr" -CA "$root/ca.crt" -CAkey "$root/ca.key" \
        -set_serial "$2" -days 1 -out "$folder/fullchain.pem" \
        -extfile <(echo 'subjectAltName=DNS:baton26.kr,DNS:www.baton26.kr') 2>/dev/null
    cat "$folder/fullchain.pem" "$folder/privkey.pem" > "$root/$1.pem"
    chmod 644 "$root/$1.pem"
}
test_pair first 1
test_pair second 2
chmod 755 "$root/nginx"
activate_pair "$root/first.pem"
start_base
app up -d --wait --wait-timeout 150 --no-deps backend frontend
backend_id=$(app ps -q backend)
data_ids=$(data ps -q | sort)
switch_site on
proxy_id=$(app ps -q nginx)
# 포트 범위, 프록시 대상과 기존 배포 검사까지 확인한다.
docker inspect --format '{{json .NetworkSettings.Ports}}' "$proxy_id" |
    jq -e '[.[][]? | .HostIp] == ["127.0.0.1","127.0.0.1","127.0.0.1"]' >/dev/null
probe_deployment backend
# 임시 DB에서만 테스트용 메일 토큰을 설정한다. 실제 SES, 별도 운영 쿠키 및 외부 DNS는 사용하지 않는다.
[[ $data_project == baton-tls-*-data && $BATON_POSTGRES_DATA_DIR == "$root/postgres" ]]
www=https://www.baton26.kr
client=(curl -q -sS --max-time 8 --noproxy '*' --connect-to "::127.0.0.1:$BATON_TLS_PORT")

# 원문과 응답 본문 대신 기대한 상태 코드만 검사한다.
expect_post() {
    local code=$1 uri=$2 input=$3 actual
    shift 3
    actual=$(printf '%s' "$input" | "${client[@]}" "$@" -H 'Content-Type: application/json' \
        --data-binary @- -o /dev/null -w '%{http_code}' "$www/api/v1/$uri")
    [[ $actual == "$code" ]] || { echo "$uri 기대 $code 실제 $actual"; return 1; }
}

# 임시 DB의 미사용 요청 한 건에만 테스트 토큰의 다이제스트를 등록한다.
test_challenge() {
    local purpose=$1 email=$2 token id
    token=$(openssl rand -hex 22)
    token=${token:0:43}
    id=$(data exec -T postgres psql -qAt -U postgres -d baton -v ON_ERROR_STOP=1 <<SQL
UPDATE auth_challenge SET secret_digest = sha256(convert_to('$token','UTF8'))
 WHERE purpose='$purpose' AND lower(target)=lower('$email') AND consumed_at IS NULL
 RETURNING id;
SQL
    )
    [[ $id =~ ^[0-9a-f-]{36}$ ]]
    jq -nc --arg id "$id" --arg token "$token" '{challengeId:$id,token:$token}'
}

# 재설정 링크는 한 번만 쓸 수 있고 다른 회원의 로그인은 유지된다.
check_reset() {
    local payload
    expect_post 202 password-resets '{"email":"OWNER@example.test"}'
    payload=$(test_challenge PASSWORD_RESET OWNER@example.test | jq -c '.password="baton-local-new-password"')
    expect_post 204 password-resets/confirm "$payload"
    expect_post 400 password-resets/confirm "$payload"
    [[ $("${client[@]}" -b "$root/OWNER.cookies" -o /dev/null -w '%{http_code}' "$www/api/v1/auth/me") == 401 ]]
    "${client[@]}" -fb "$root/INSTRUCTOR.cookies" "$www/api/v1/auth/me" | jq -e '.role == "INSTRUCTOR"' >/dev/null
    echo '재설정 완료, 링크 재사용 거부 및 해당 회원의 세션만 만료 확인'
}

# 실제 메일 없이 가입부터 로그인까지 동일한 API를 통과한다.
signup_and_login() {
    local role=$1 email="$1@example.test" jar="$root/$1.cookies" csrf json
    json=$(jq -nc --arg email "$email" --arg role "$role" \
        '{email:$email, role:$role, password:"baton-local-only", agreedTerms:[
        {type:"SERVICE_TERMS",version:"0.1"},{type:"PRIVACY_POLICY",version:"0.1"}]}')
    expect_post 201 accounts "$json"
    expect_post 204 email-verifications/confirm "$(test_challenge EMAIL_VERIFY "$email")"
    json=$(jq -c '{email,password}' <<<"$json")
    expect_post 403 auth/login "$json"
    csrf=$("${client[@]}" -c "$jar" "$www/api/v1/auth/csrf" | jq -er '.token')
    expect_post 200 auth/login "$json" -H "X-XSRF-TOKEN: $csrf" -b "$jar" -c "$jar"
}

# 사용자별 세션을 교차 검사한다. 인증서 갱신 후에도 같은 기기로 유지되는지 재검사한다.
check_accounts() {
    local role
    for role in OWNER INSTRUCTOR; do
        "${client[@]}" -fb "$root/$role.cookies" "$www/api/v1/auth/me" |
            jq -e --arg role "$role" '.role == $role' >/dev/null
    done
}

signup_and_login OWNER
signup_and_login INSTRUCTOR
check_accounts
echo '원장과 강사 가입, 테스트용 이메일 인증, CSRF 없는 로그인 거부와 세션 격리 확인'
serving "$root/first/fullchain.pem"
activate_pair "$root/second.pem"
serving "$root/second/fullchain.pem"
check_accounts
# 손상된 설정은 반영을 거부하고 직전 인증서로 복귀해야 한다.
echo 'bad test fixture' > "$root/bad.pem"
chmod 644 "$root/bad.pem"
if activate_pair "$root/bad.pem" 2>"$root/expected-failure"; then exit 1; fi
grep -q 'cannot load certificate' "$root/expected-failure"
serving "$root/second/fullchain.pem"
cmp -s "$root/nginx/site.pem" <(cat "$root/second/fullchain.pem" "$root/second/privkey.pem")
check_accounts
check_reset
# 같은 IP에서 잘못된 인증 요청을 반복하면 거절한다. 조회와 다른 경로는 계속 동작해야 한다.
for attempt in {1..24}; do
    status=$("${client[@]}" -o /dev/null -w '%{http_code}' -d '' "$www/api/v1/auth/login")
    if [[ $status == 429 ]]; then break; fi
    [[ $status == 403 ]]
done
[[ $status == 429 ]]
echo '인증 쓰기 요청의 과도한 반복 거절 확인'
if app logs --no-log-prefix nginx 2>&1 | grep -E 'example[.]test|google-site-verification|XSRF|/api/|role=owner|__Host-baton-' >/dev/null; then
    echo "요청 정보가 프록시 로그에 남았습니다." >&2
    exit 1
fi
[[ $proxy_id == "$(app ps -q nginx)" ]]
echo 'Nginx 교체 없이 인증서 변경 및 잘못된 파일 복귀 확인'
bash "$bundle/scripts/https/probe.sh" all "$home/state/google-site-verification"
switch_site off
[[ $(app ps -q backend) == "$backend_id" && $(data ps -q | sort) == "$data_ids" ]]
echo 'HTTP 검사 경로 복귀, 백엔드 및 데이터 컨테이너 유지 확인'
