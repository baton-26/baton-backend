#!/bin/sh
# 로컬 통합 환경을 변경하지 않고 준비 상태와 프록시 경로를 검사한다.
set -eu
cd "$(dirname "$0")/../.."

# config --quiet로 접속 정보가 출력되지 않게 한다.
app() {
    docker compose --env-file .env.stack -f infra/docker/compose.app.yml "$@"
}

# 데이터 프로젝트는 앱을 교체하는 동안에도 따로 실행된다.
data() {
    docker compose --env-file .env.stack -f infra/docker/compose.data.yml "$@"
}

# 각 서비스가 준비됐는지, Nginx 외에 호스트로 게시된 포트가 없는지 검사한다.
check_service() {
    project=$1
    service=$2
    id=$("$project" ps -q "$service")
    if [ -z "$id" ] || [ "$(docker inspect -f '{{.State.Health.Status}}' "$id")" != healthy ]; then
        echo "$service 상태 검사 실패" >&2
        exit 1
    fi
    if [ "$service" != nginx ] && [ -n "$(docker port "$id")" ]; then
        echo "$service 포트가 호스트에 공개되어 있습니다." >&2
        exit 1
    fi
    echo "$service 정상"
}

# 응답 본문이나 쿠키는 출력하지 않고 상태 코드만 대조한다.
check_http() {
    code=$(curl -sS --max-time 10 -o /dev/null -w '%{http_code}' "$base$1")
    if [ "$code" != "$2" ]; then
        echo "$1 응답이 예상과 다릅니다. 기대 $2, 실제 $code" >&2
        exit 1
    fi
}

data config --quiet
app config --quiet
check_service data postgres
check_service data redis
check_service app frontend
check_service app backend
check_service app nginx
app exec -T nginx nginx -t

base="http://$(app port nginx 8080)"
check_http / 200
check_http /brand/google.svg 200
check_http /actuator/health 404
app exec -T backend curl -fsS --max-time 4 -o /dev/null http://127.0.0.1:8080/actuator/health

# 응답 본문에 지정한 이름과 문자열 값이 있는지 확인한다. 본문은 출력하지 않는다.
has_field() {
    printf '%s' "$body" | grep -Eq "\"$1\"[[:space:]]*:[[:space:]]*\"$2\""
}

# 로그인 없이 읽는 업무 API가 생기기 전에는 로그인하지 않은 요청의 401로 확인한다.
# 공통 오류 형식의 code와 원래 경로까지 대조한다. 공통 오류 형식 이전에 만든 이미지는
# Spring의 기본 404로 확인하며, 이 분기는 배포 검사(deploy.sh)의 것과 함께 지운다.
probe=/api/v1/infrastructure-check
response=$(curl -sS --max-time 10 -H 'Accept: application/json' -w '\n%{http_code}' "$base$probe")
code=$(printf '%s' "$response" | tail -n 1)
body=$(printf '%s' "$response" | sed '$d')
case "$code" in
    401) has_field code AUTH_LOGIN_REQUIRED && has_field instance "$probe" ;;
    404) has_field path "$probe" ;;
    *) false ;;
esac || {
    echo "$probe 응답이 예상과 다릅니다. 실제 $code. Spring Boot에서 원래 요청 경로를 확인할 수 없습니다." >&2
    exit 1
}
echo "웹, 정적 파일, API 경로와 내부 상태 검사 접근 범위를 확인했습니다."
