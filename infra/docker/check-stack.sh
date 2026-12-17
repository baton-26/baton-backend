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

# 업무 API가 생기기 전에는 Spring의 기본 404가 돌려주는 원래 경로까지 대조한다.
probe=/api/v1/infrastructure-check
check_http "$probe" 404
body=$(curl -sS --max-time 10 -H 'Accept: application/json' "$base$probe")
if ! printf '%s' "$body" | grep -Eq '"path"[[:space:]]*:[[:space:]]*"/api/v1/infrastructure-check"'; then
    echo "Spring Boot에서 원래 요청 경로를 확인할 수 없습니다." >&2
    exit 1
fi
echo "웹, 정적 파일, API 경로와 내부 상태 검사 접근 범위를 확인했습니다."
