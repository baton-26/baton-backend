#!/bin/bash
# 호스트명과 SNI는 운영과 같고 TCP 연결은 로컬로만 보낸다. 쿠키와 본문은 출력하지 않는다.
set -euo pipefail
www=https://www.baton26.kr
mode=${1:-all}
expected=${2:-/opt/baton/state/google-site-verification}
[[ $mode == frontend || $mode == backend || $mode == all ]] || exit 2

# curl의 사용자 설정과 환경 프록시가 테스트를 외부로 보내지 못하게 한다.
request() {
    curl -q -sS --max-time 8 --noproxy '*' \
        --connect-to "::127.0.0.1:${BATON_TLS_PORT:-18443}" "$@"
}

# HTTP와 기본 도메인은 경로와 쿼리를 보존하며 대표 주소로 한 번만 이동한다.
if [[ $mode != backend ]]; then
    target='/guide?role=owner'
    for origin in http://baton26.kr http://www.baton26.kr https://baton26.kr; do
        port=${BATON_REDIRECT_PORT:-18081}
        if [[ $origin == https:* ]]; then port=${BATON_TLS_PORT:-18443}; fi
        result=$(curl -q -sS --max-time 5 --noproxy '*' --connect-to "::127.0.0.1:$port" \
            -o /dev/null -w '%{http_code} %{redirect_url}' "$origin$target")
        [[ $result == "308 $www$target" ]]
    done
    tag=$(cat "$expected")
    [[ $tag =~ ^[A-Za-z0-9_-]{20,128}$ ]]
    page=$(request -f "$www/")
    [[ $page == *"name=\"google-site-verification\" content=\"$tag\""* ]]
    naver=${expected%/*}/naver-site-verification
    if [[ -e $naver || -L $naver ]]; then
        [[ -f $naver && ! -L $naver ]]
        tag=$(cat "$naver")
        [[ $tag =~ ^[A-Za-z0-9_-]{20,128}$ ]]
        [[ $page == *"name=\"naver-site-verification\" content=\"$tag\""* ]]
    fi
    [[ $(request -f "$www/sitemap.xml") == *"<loc>$www"* ]]
    [[ $(request -o /dev/null -w '%{http_code}' "$www/brand/google.svg") == 200 ]]
    [[ $(request -H 'Host: invalid.example' -o /dev/null -w '%{http_code}' "$www/") == 421 ]]
    echo 'HTTPS 대표 주소, 검색 인증, 사이트맵 및 호스트 제한 정상'
fi

if [[ $mode != frontend ]]; then
    response=$(request -w '\n%{http_code}' "$www/api/v1/auth/me")
    [[ ${response##*$'\n'} == 401 ]]
    jq -e '.code == "AUTH_LOGIN_REQUIRED" and .instance == "/api/v1/auth/me"' \
        <<<"${response%$'\n'*}" >/dev/null 2>&1
    csrf=$(request -D - "$www/api/v1/auth/csrf")
    grep -qi '^HTTP/[^ ]* 200' <<<"$csrf"
    grep -qi '^cache-control: .*no-store' <<<"$csrf"
    cookie=$(grep -i '^set-cookie: __Host-baton-csrf=' <<<"$csrf")
    for flag in 'Path=/' Secure HttpOnly SameSite=Lax; do [[ $cookie == *"$flag"* ]]; done
    [[ $cookie != *Domain=* ]]
    jq -e '.header == "X-XSRF-TOKEN" and (.token | length > 10)' \
        <<<"${csrf#*$'\r\n\r\n'}" >/dev/null 2>&1
    [[ $(request -o /dev/null -w '%{http_code}' "$www/actuator/health") == 404 ]]
    echo 'HTTPS 비로그인 401, CSRF 200, 보호 쿠키, 캐시 금지 및 Actuator 차단 정상'
fi
