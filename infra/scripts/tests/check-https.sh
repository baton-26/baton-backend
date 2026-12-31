#!/bin/bash
# 새 프로젝트와 임시 CA를 사용한다. 실제 DNS, SES, 회원 데이터에 접근하지 않는다.
set -euo pipefail
[[ ( $# == 8 && $3 =~ ^--compare-(local|ec2)$ && $4 =~ ^(legacy|bluegreen)$ &&
    $5 =~ ^(backend|frontend)$ && -n $6 && $7 =~ ^(deploy|rollback)$ && $8 =~ ^(2|10|50|100)$ ) ||
    $# == 2 || ( $# == 4 && $3 =~ ^--(backend|frontend)-blue-green$ && -n $4 ) ||
    ( $# == 3 && $3 =~ ^--(blue-green|backend-blue-green|recovery|load-local|load-local-full|load-ec2|rebuild-seed|rebuild)$ ) ]] || {
    echo 'check-https.sh <백엔드> <프론트> --compare-local legacy|bluegreen backend|frontend <후보> deploy|rollback 2|10|50|100' >&2
    echo 'check-https.sh <기존 백엔드> <프론트> --backend-blue-green [후보 백엔드]' >&2
    echo 'check-https.sh <백엔드> <기존 프론트> --frontend-blue-green <후보 프론트>' >&2
    echo "check-https.sh <backend-image> <frontend-image> [--blue-green|--backend-blue-green|--recovery|--load-local|--load-local-full|--load-ec2|--rebuild-seed|--rebuild]" >&2
    exit 2
}
# 로컬 소켓만 사용한다. 원격 Docker에서 장애 시험이나 임시 경로 마운트를 시도하지 않는다.
[[ ${DOCKER_HOST:-unix://} == unix://* && $(docker context inspect --format '{{.Endpoints.docker.Host}}') == unix://* ]] ||
    { echo '로컬 Docker 소켓이 필요합니다.' >&2; exit 2; }
docker image inspect "$1" "$2" >/dev/null
export NO_PROXY='*' no_proxy='*'
cd "$(dirname "$0")/../../.."
source infra/scripts/https/certificate.sh
source infra/scripts/https/site.sh
# EC2에서만 일회용 데이터 디스크를 사용한다. 운영 서버나 루트 디스크로 대체하지 않는다.
base=/tmp
if [[ ${3:-} == --load-ec2 || ${3:-} == --compare-ec2 ]]; then
    [[ -f /run/baton-load-target && ! -e /opt/baton && $(hostname -I) == *"10.74.3.10 "* ]]
    mountpoint -q /data
    base=/data
fi
if [[ ${3:-} == --rebuild* ]]; then
    [[ -d ${BATON_REBUILD_DIR:?} && ! -L $BATON_REBUILD_DIR && ! -e /opt/baton ]]
    if [[ -f /run/baton-rebuild ]]; then
        mountpoint -q /data
        base=/data
    fi
fi
root=$(mktemp -d "$base/baton-https.XXXXXXXX")
home=$root
app_project=baton-tls-$(openssl rand -hex 6)
data_project=$app_project-data
export BATON_POSTGRES_DATA_DIR=$root/postgres BATON_TLS_DIR=$root/nginx
export BATON_DATA_NETWORK=$data_project-internal
export BATON_BACKEND_IMAGE=$1 BATON_FRONTEND_IMAGE=$2
export BATON_SES_ENABLED=false BATON_SES_USERNAME="" BATON_SES_PASSWORD="" BATON_SIGNUP_ENABLED=true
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

paused_redis=
session_sampler=
holding_pid=
browser_pid=
measurement_pid=
# 외부 환경에 같은 이름이 있어도 이 실행에서 직접 붙인 태그만 정리한다.
unset slot_images
slot_images=()
# 응답 지연 시험 중 중단돼도 같은 임시 Redis만 해제한 뒤 정리한다.
cleanup() {
    if [[ -n $measurement_pid ]]; then
        kill "$measurement_pid" 2>/dev/null || true
        wait "$measurement_pid" || true
    fi
    if [[ -n $browser_pid ]]; then
        kill "$browser_pid" 2>/dev/null || true
        wait "$browser_pid" || true
    fi
    # 설정 렌더링 검사 도중 중단돼도 공개 포트 표시가 정리를 막지 않게 한다.
    if [[ $root =~ ^/(tmp|data)/baton-https[.][a-zA-Z0-9]{8}$ ]]; then rm -f "$root/enable-public-web"; fi
    if [[ -n $holding_pid ]]; then
        kill "$holding_pid" 2>/dev/null || true
        wait "$holding_pid" || true
    fi
    if [[ -n $session_sampler && $root =~ ^/tmp/baton-https[.][a-zA-Z0-9]{8}$ ]]; then
        rm -f "$root/sampling"
        wait "$session_sampler" || true
    fi
    if [[ -n $paused_redis ]]; then docker unpause "$paused_redis" >/dev/null 2>&1 || true; fi
    if [[ -n ${slot_images:-} ]]; then
        # 비활성 프로필의 백엔드도 Compose 정의에 남아 있으므로 명시적으로 정리한다.
        app --profile slots down --timeout 10 --remove-orphans >/dev/null || return 1
        [[ -z $(docker ps -aq --filter "label=com.docker.compose.project=$app_project") ]] || return 1
    else
        app down --timeout 10 >/dev/null || return 1
    fi
    data down --timeout 15 >/dev/null || return 1
    if [[ -n ${slot_images:-} ]]; then docker image rm "${slot_images[@]}" >/dev/null || return 1; fi
    if [[ $root =~ ^/(tmp|data)/baton-https[.][a-zA-Z0-9]{8}$ ]]; then rm -rf -- "$root"; fi
}
trap cleanup EXIT
set -E
trap 'echo "HTTPS 검사 실패 (${BASH_SOURCE[0]}:$LINENO)" >&2' ERR
mkdir "$root/postgres" "$root/state" "$root/nginx"
# PostgreSQL 18은 권한을 낮춘 뒤 마운트 지점을 통과한다. 바깥 임시 폴더와 실제 PGDATA는 0700이다.
chmod 0755 "$root/postgres"
echo local-https-verify-google-123456 > "$root/state/google-site-verification"
echo local-https-verify-naver-123456 > "$root/state/naver-site-verification"
openssl req -new -newkey rsa:2048 -nodes -x509 -days 2 -subj '/CN=Baton Test CA' \
    -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign \
    -addext subjectKeyIdentifier=hash -keyout "$root/ca.key" -out "$root/ca.crt" 2>/dev/null

# 두 주소를 인증하는 단기 서버 키를 만든다. 외부에서 읽을 수 없는 임시 루트 안에서만 사용한다.
test_pair() {
    local folder=$root/$1
    mkdir -m 755 "$folder"
    openssl req -new -newkey rsa:2048 -nodes -subj '/CN=www.baton26.kr' \
        -keyout "$folder/privkey.pem" -out "$root/server.csr" 2>/dev/null
    openssl x509 -req -in "$root/server.csr" -CA "$root/ca.crt" -CAkey "$root/ca.key" \
        -set_serial "$2" -days 1 -out "$folder/fullchain.pem" \
        -extfile <(printf '%s\n' 'subjectAltName=DNS:baton26.kr,DNS:www.baton26.kr,DNS:load.baton.invalid' \
            'authorityKeyIdentifier=keyid,issuer') 2>/dev/null
    cat "$folder/fullchain.pem" "$folder/privkey.pem" > "$root/$1.pem"
    chmod 644 "$root/$1.pem"
}
if [[ ${3:-} == --compare-* ]]; then
    source infra/scripts/tests/load/deployment.sh
    prepare_comparison "$@"
fi
test_pair first 1
test_pair second 2
chmod 755 "$root/nginx"
activate_pair "$root/first.pem"
if [[ ${3:-} =~ ^--((frontend-|backend-)?blue-green)$ ]]; then
    source infra/scripts/tests/bluegreen.sh
    if [[ $3 == --frontend-blue-green ]]; then
        prepare_slot_images "" "$4"
        state=$home/state
        touch "$home/enable-signup"
        source infra/scripts/tests/frontend-bluegreen.sh
    else
        prepare_slot_images "${4:-}"
    fi
    # 관리형 단일 백엔드를 먼저 기동한다. 실제 배포처럼 프록시 이전보다 먼저 담당을 설정한다.
    (lock_deployment 5 && route_state jobs)
    if [[ $3 == --backend-blue-green ]]; then
        source infra/scripts/tests/backend-bluegreen.sh
        prepare_backend_test
    fi
fi
start_base
if [[ ${3:-} == --rebuild ]]; then
    # 격리된 복원본으로부터 전달받은 구조와 공개 자료만 빈 앱 DB에 가져온다.
    source infra/scripts/tests/rebuild/import.sh
    import_catalog
fi
if [[ ${3:-} == --load-* ]]; then
    app -f "$bundle/scripts/tests/load/fixture.yml" up -d --wait --wait-timeout 150 --no-deps backend frontend
else
    app up -d --wait --wait-timeout 150 --no-deps backend frontend
fi
backend_id=$(app ps -q backend)
data_ids=$(data ps -q | sort)
switch_site on
if [[ ${3:-} == --backend-blue-green ]]; then
    # 초기 HTTPS 전환이 프론트도 교체하므로 그 뒤에 백엔드 단독 시험의 내부 주소를 준비한다.
    echo 'services: {frontend: {environment: {BATON_BOARD_API_ORIGIN: "http://nginx:8084"}}}' > "$root/board.yml"
    app -f "$root/board.yml" up -d --wait --wait-timeout 90 --no-deps frontend
fi
proxy_id=$(app ps -q nginx)
if [[ ${3:-} == --blue-green ]]; then
    check_bluegreen
    exit 0
fi
# 격리 시험에서는 공개 설정을 렌더링만 한다. 운영 포트는 실제로 열지 않는다.
(
    # 이 검사는 실제 포트 공개 동작을 호출하지 않는다.
    switch_site() { return 0; }
    if switch_web_ports public; then echo '가입 허용 상태에서 공개가 허용됐습니다.' >&2; exit 1; fi
    [[ ! -e $home/enable-public-web ]]
)
touch "$home/enable-public-web"
app config --format json | jq -e '
    [.services.nginx.ports[] | select(.host_ip == "0.0.0.0") | [.published, .target]] | sort ==
    [["443",8443],["80",8082]]' >/dev/null
mv "$home/state/naver-site-verification" "$root/absent"
if app config --quiet; then echo "네이버 인증 누락을 허용했습니다." >&2; exit 1; fi
mv "$root/absent" "$home/state/naver-site-verification"
rm "$home/enable-public-web"
echo '검색 인증 두 건과 공개 포트 설정 검사 완료'
# 포트 범위, 프록시 대상과 기존 배포 검사까지 확인한다.
docker inspect --format '{{json .NetworkSettings.Ports}}' "$proxy_id" |
    jq -e --arg mode "${3:-}" '
        [.[][]? | [.HostIp,.HostPort]] as $ports |
        ([$ports[] | select(.[0] == "127.0.0.1")] | length) == 3 and
        [$ports[] | select(.[0] != "127.0.0.1")] ==
        (if $mode == "--compare-ec2" then [["10.74.3.10","18443"]] else [] end)' >/dev/null
frontend_id=$(app ps -q frontend)
pg_id=$(data ps -q postgres)
redis_id=$(data ps -q redis)
# 네 서비스는 호스트에 포트를 열지 않으며 DB 전용망에는 백엔드와 두 저장소만 붙는다.
docker inspect --format '{{json .NetworkSettings.Ports}}' "$backend_id" "$frontend_id" "$pg_id" "$redis_id" |
    jq -se 'length == 4 and all(.[]; [.[][]?] == [])' >/dev/null
docker network inspect "$BATON_DATA_NETWORK" |
    jq -e --arg api "$backend_id" --arg pg "$pg_id" --arg redis "$redis_id" \
        '.[0] | .Internal and ((.Containers | keys) == ([$api,$pg,$redis] | sort))' >/dev/null
echo 'Nginx 시험 포트 확인, PostgreSQL·Redis 전용망 분리 확인'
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
    printf '%s\n' "$token" >> "$root/markers"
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

# 시험용 쿠키 셋을 로그 검사용으로만 기록한다. 파일은 임시 프로젝트와 함께 삭제한다.
record_test_cookies() {
    awk '$6 ~ /^__Host-baton-(access|refresh|csrf)$/ && length($7) {
        print $7
        seen[$6] = 1
    }
    END {exit !(seen["__Host-baton-access"] && seen["__Host-baton-refresh"] && seen["__Host-baton-csrf"])}' \
        "$1" >> "$root/markers"
}

# 세션 소실 뒤에도 같은 계정으로 처음부터 로그인할 수 있어야 한다.
login_test_member() {
    local jar="$root/$1.cookies" csrf json name flag cookie
    json=$(jq -nc --arg email "$1@example.test" '{email:$email,password:"baton-local-only"}')
    csrf=$("${client[@]}" -c "$jar" "$www/api/v1/auth/csrf" | jq -er '.token')
    printf '%s\n' "$csrf" >> "$root/markers"
    expect_post 200 auth/login "$json" -H "X-XSRF-TOKEN: $csrf" -b "$jar" -c "$jar" -D "$root/login.headers"
    for name in access refresh; do
        cookie=$(grep -i "^set-cookie: __Host-baton-$name=" "$root/login.headers")
        for flag in 'Path=/' Secure HttpOnly SameSite=Lax; do [[ $cookie == *"$flag"* ]]; done
        [[ $cookie != *Domain=* ]]
    done
    record_test_cookies "$jar"
}

# 실제 메일 없이 가입부터 로그인까지 동일한 API를 통과한다.
signup_and_login() {
    local role=$1 email="$1@example.test" json
    json=$(jq -nc --arg email "$email" --arg role "$role" \
        '{email:$email, role:$role, password:"baton-local-only", agreedTerms:[
        {type:"SERVICE_TERMS",version:"0.1"},{type:"PRIVACY_POLICY",version:"0.1"}]}')
    expect_post 201 accounts "$json"
    expect_post 204 email-verifications/confirm "$(test_challenge EMAIL_VERIFY "$email")"
    json=$(jq -c '{email,password}' <<<"$json")
    expect_post 403 auth/login "$json"
    login_test_member "$role"
}

# 사용자별 세션을 교차 검사한다. 인증서 갱신 후에도 같은 기기로 유지되는지 재검사한다.
check_accounts() {
    local role
    for role in OWNER INSTRUCTOR; do
        "${client[@]}" -fb "$root/$role.cookies" -D "$root/me.headers" "$www/api/v1/auth/me" |
            jq -e --arg role "$role" --arg id "$(cat "$root/$role.id")" \
                'keys == ["id","role"] and .role == $role and .id == $id' >/dev/null
        grep -qi '^cache-control: .*private.*no-store' "$root/me.headers"
    done
}

# 최초 가입 결과를 DB에서 읽어 세션 조회와 대조한다. 복구 후에도 같은 두 ID여야 한다.
remember_test_accounts() {
    local role id
    for role in OWNER INSTRUCTOR; do
        id=$(data exec -T postgres psql -qAt -U postgres -d baton -v ON_ERROR_STOP=1 \
            -c "SELECT account_id FROM auth_identity
                WHERE provider='EMAIL' AND provider_subject=lower('$role@example.test')")
        [[ $id =~ ^[0-9a-f-]{36}$ ]]
        printf '%s\n' "$id" > "$root/$role.id"
    done
    [[ $(cat "$root/OWNER.id") != "$(cat "$root/INSTRUCTOR.id")" ]]
}

printf '%s\n' 'example.test' 'baton-local-only' 'baton-local-new-password' 'query-test-private' > "$root/markers"
signup_and_login OWNER
signup_and_login INSTRUCTOR
remember_test_accounts
check_accounts
echo '원장과 강사 가입, 테스트용 이메일 인증, CSRF 없는 로그인 거부와 세션 격리 확인'
if [[ ${3:-} == --compare-* ]]; then
    run_comparison
    exit 0
fi
if [[ ${3:-} == --frontend-blue-green ]]; then
    check_frontend_bluegreen
    exit 0
fi
if [[ ${3:-} == --backend-blue-green ]]; then
    check_backend_bluegreen
    exit 0
fi
if [[ ${3:-} == --rebuild-seed ]]; then
    # 로컬 예행연습에만 쓸 가상 회원이 담긴 원본을 만든다.
    [[ ! -e /run/baton-rebuild && ! -e $BATON_REBUILD_DIR/seed ]]
    data exec -T postgres pg_dump -Fc --no-owner --no-acl -U postgres baton > "$BATON_REBUILD_DIR/seed"
    exit 0
elif [[ ${3:-} == --rebuild ]]; then
    "${client[@]}" -fb "$root/OWNER.cookies" "$www/api/v1/regions" | jq -e '.items[0].level == "SIDO"' >/dev/null
    check_accounts
    echo 'REBUILD_WEB_OK'
    exit 0
fi
if [[ ${3:-} == --load-* ]]; then
    source "$bundle/scripts/tests/load/target.sh"
    serve_load_test "$3"
    exit 0
fi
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
if [[ ${3:-} == --recovery ]]; then
    source infra/scripts/tests/recovery.sh
    check_recovery
fi
check_reset
# 같은 IP에서 잘못된 인증 요청을 반복하면 거절한다. 조회와 다른 경로는 계속 동작해야 한다.
for attempt in {1..24}; do
    status=$("${client[@]}" -o /dev/null -w '%{http_code}' -d '' "$www/api/v1/auth/login")
    if [[ $status == 429 ]]; then break; fi
    [[ $status == 403 ]]
done
[[ $status == 429 ]]
echo '인증 쓰기 요청의 과도한 반복 거절 확인'
"${client[@]}" -fsS -o /dev/null "$www/guide?role=owner&probe=query-test-private"
proxy_log=$(app logs --no-log-prefix nginx 2>&1)
grep -q 'upstream=' <<<"$proxy_log"
if grep -Ei 'google-site-verification|XSRF|/api/|role=owner|__Host-baton-' <<<"$proxy_log" >/dev/null; then
    echo "요청 정보가 프록시 로그에 남았습니다." >&2
    exit 1
fi
app_log=$(app logs --no-log-prefix backend frontend 2>&1)
[[ -n $app_log && -s $root/markers ]]
if grep -iF -f "$root/markers" <<<"$proxy_log"$'\n'"$app_log" >/dev/null; then
    echo '테스트 이메일, 암호, 쿠키 또는 쿼리 값이 앱 로그에 남았습니다.' >&2
    exit 1
elif [[ $? != 1 ]]; then
    echo '로그 대조에 실패했습니다.' >&2
    exit 1
fi
echo '프록시와 두 앱 로그에서 시험용 개인정보·인증값 미검출'
[[ $proxy_id == "$(app ps -q nginx)" ]]
echo 'Nginx 교체 없이 인증서 변경 및 잘못된 파일 복귀 확인'
bash "$bundle/scripts/https/probe.sh" all "$home/state/google-site-verification"
switch_site off
[[ $(app ps -q backend) == "$backend_id" && $(data ps -q | sort) == "$data_ids" ]]
echo 'HTTP 검사 경로 복귀, 백엔드 및 데이터 컨테이너 유지 확인'
