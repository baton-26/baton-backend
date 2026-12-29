#!/bin/bash
# 로컬과 CI 전용. 외부 포트 없이 새 네트워크와 컨테이너에서 실제 JAR로 Flyway를 실행한다.
set -euo pipefail
cd "$(dirname "$0")/../../.."
# shellcheck source=../deploy.sh
source infra/scripts/deploy.sh
[[ ${DOCKER_HOST:-unix://} == unix://* && $(docker context inspect --format '{{.Endpoints.docker.Host}}') == unix://* ]] ||
    { echo '로컬 Docker 소켓이 필요합니다.' >&2; exit 2; }
jar=$(find "$PWD/build/libs" -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar')
[[ -f "$jar" ]] || { echo '먼저 ./gradlew bootJar로 실행 JAR 하나를 준비하세요.' >&2; exit 2; }
project="baton-migrations-$(openssl rand -hex 8)"
data_project="$project-data"
app_project="$project-app"
sha=$(git rev-parse HEAD)
# 운영과 같은 고정 이미지 세 개를 쓰고, 자격 증명은 이 시험에서만 사용한다.
pg_image=$(awk '/image: postgres:/ {print $2}' infra/docker/compose.data.yml)
redis_image=$(awk '/image: redis:/ {print $2}' infra/docker/compose.data.yml)
jre_image=$(awk '/^FROM eclipse-temurin:21-jre/ {print $2}' Dockerfile)
POSTGRES_PASSWORD=$(openssl rand -hex 32)
BATON_DB_PASSWORD=$(openssl rand -hex 32)
BATON_JWT_PRIVATE_KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null |
    openssl pkcs8 -topk8 -nocrypt -outform DER | openssl base64 -A)
export POSTGRES_PASSWORD BATON_DB_PASSWORD BATON_JWT_PRIVATE_KEY
export SPRING_DATASOURCE_PASSWORD="$BATON_DB_PASSWORD"
pg='' redis='' api=''

# 생성에 성공해 ID를 받은 시험 컨테이너만 삭제한다. 기존 Compose 프로젝트는 사용하지 않는다.
cleanup() {
    local id
    for id in "$api" "$redis" "$pg"; do
        if [[ "$id" =~ ^[0-9a-f]{64}$ ]]; then docker rm -fv "$id" >/dev/null || true; fi
    done
    docker network rm "$project" >/dev/null
}

# 준비 중에도 종료된 컨테이너는 즉시 실패로 처리한다.
wait_healthy() {
    local i status
    for ((i=0; i<90; i++)); do
        status=$(docker inspect -f '{{.State.Status}} {{.State.Health.Status}}' "$1")
        case "$status" in
            "running healthy") return 0 ;;
            "running starting") sleep 1 ;;
            *) break ;;
        esac
    done
    echo "시험 서비스 준비 실패 ($status)" >&2
    return 1
}

# 실패 사례는 방금 만든 격리 PostgreSQL에만 주입한다.
test_sql() {
    docker exec "$pg" psql -XqAtw -U baton -d baton -v ON_ERROR_STOP=1 -c "$1"
}

# 서버가 출력한 결과와 종료 코드가 모두 예상한 경우만 통과시킨다.
expect_failure() {
    local report
    if report=$(verify_migrations "$sha"); then return 1; fi
    [[ "$report" == "BATON_MIGRATIONS_V1 $sha $1 "* ]]
}

docker network create --internal "$project" >/dev/null
trap cleanup EXIT
pg=$(docker run -d --network "$project" --network-alias postgres --tmpfs /var/lib/postgresql \
    --label "com.docker.compose.project=$data_project" --label com.docker.compose.service=postgres \
    --mount "type=bind,src=$PWD/infra/docker/init-local.sql,dst=/docker-entrypoint-initdb.d/01-baton.sql,readonly" \
    --health-cmd 'pg_isready -h 127.0.0.1 -U baton -d baton' --health-interval 2s --health-retries 30 \
    -e POSTGRES_DB=baton -e POSTGRES_PASSWORD -e BATON_DB_PASSWORD "$pg_image")
redis=$(docker run -d --network "$project" --network-alias redis --tmpfs /data "$redis_image" \
    redis-server --save '' --appendonly no)
wait_healthy "$pg"
api=$(docker run -d --network "$project" --read-only --tmpfs /tmp --user 10001:10001 \
    --label "com.docker.compose.project=$app_project" --label com.docker.compose.service=backend \
    --mount "type=bind,src=$jar,dst=/app/baton.jar,readonly" \
    --health-cmd 'curl -fsS --max-time 4 -o /dev/null http://127.0.0.1:8080/actuator/health' \
    --health-interval 2s --health-retries 40 -e BATON_JWT_PRIVATE_KEY -e SPRING_DATASOURCE_PASSWORD \
    -e SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/baton -e SPRING_DATASOURCE_USERNAME=baton \
    -e SPRING_DATA_REDIS_HOST=redis "$jre_image" java -jar /app/baton.jar)
wait_healthy "$api"
first=$(verify_migrations "$sha")
[[ "$first" == "BATON_MIGRATIONS_V1 $sha OK "* && "$(verify_migrations "$sha")" == "$first" ]]
# 서버 검증기가 실제로 출력한 한 줄을 Actions와 동일한 방식으로 현재 소스와 대조한다.
(
    cd infra/scripts/migrations
    python3 -B - "$sha" "$first" <<'PY'
import sys
import report

summary = []
invocation = {"status": "Success", "code": 0, "output": sys.argv[2]}
if not report.evaluate(invocation, sys.argv[1], report.checkout_migrations(), summary):
    sys.exit("배포 JAR과 저장소의 마이그레이션 검증 결과가 다릅니다.")
print("격리 DB와 배포 커밋의 SQL 전체 목록 일치")
PY
)
echo "실제 Flyway 적용 및 동일 버전 재검사 통과"

# 인덱스 이력이 성공해도 실제 인덱스가 없거나 잘못된 대상이면 거부한다.
test_sql "DROP INDEX public.operator_recommendation_request"
expect_failure INDEX
test_sql "CREATE UNIQUE INDEX operator_recommendation_request ON public.progress_event (actor_id)"
expect_failure INDEX
test_sql "DROP INDEX public.operator_recommendation_request"
test_sql "$(cat src/main/resources/db/migration/matching/V*__index_operator_recommendations.sql)"
[[ "$(verify_migrations "$sha")" == "$first" ]]
echo "중복 추천 방지 인덱스 누락·정의 불일치 차단 확인"

# 최신 버전과 건수가 그대로여도 이전 행이 바뀌면 차단한다.
test_sql "UPDATE public.flyway_schema_history SET script='unexpected.sql' WHERE installed_rank=1"
expect_failure MISMATCH
test_sql "UPDATE public.flyway_schema_history SET success=false WHERE installed_rank=1"
expect_failure FAILED_ROW
echo "이력 불일치 및 실패 행 차단 확인"
