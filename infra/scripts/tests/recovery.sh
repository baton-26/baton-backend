#!/bin/bash
# check-https.sh --recovery가 만든 임시 프로젝트만 검사한다. 운영 배포 묶음에 포함하지 않는다.

# Compose 프로젝트, 서비스와 전체 ID가 모두 일치할 때만 컨테이너를 조작한다.
assert_test_container() {
    local id=$1 project=$2 service=$3
    [[ $id =~ ^[0-9a-f]{64}$ ]]
    [[ $(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' "$id") == "$project" ]]
    [[ $(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$id") == "$service" ]]
    local pid_mode
    pid_mode=$(docker inspect -f '{{.HostConfig.PidMode}}' "$id")
    [[ -z $pid_mode || $pid_mode == private ]]
    [[ $(docker inspect -f '{{.HostConfig.RestartPolicy.Name}}' "$id") == unless-stopped ]]
}

# 외부에서 stop이나 restart를 호출하지 않는다. 서비스 종료 후 동일 컨테이너의 재시작을 관찰한다.
check_automatic_restart() {
    local service=$1 id=$2 start=$SECONDS state
    [[ $(docker inspect -f '{{.RestartCount}} {{.State.Health.Status}}' "$id") == '0 healthy' ]]
    case $service in
        backend|redis) docker exec "$id" sh -c 'kill -TERM 1' ;;
        # 즉시 종료 모드로 체크포인트 없는 PostgreSQL 복구를 시험한다.
        postgres) docker exec --user postgres "$id" sh -c 'kill -QUIT 1' ;;
        *) return 1 ;;
    esac
    while (( SECONDS - start < 120 )); do
        state=$(docker inspect -f '{{.RestartCount}} {{.State.Health.Status}}' "$id")
        if [[ $state == '1 healthy' ]]; then
            echo "$service 자동 재시작 1회, 상태 검사 통과까지 $((SECONDS - start))초"
            return 0
        fi
        sleep 1
    done
    echo "$service 자동 복구 시간 초과 ($state)" >&2
    return 1
}

# 기존 쿠키로 보호 요청과 토큰 재발급을 각각 보낸다. 장애 시 쿠키를 바꾸는 응답도 거부한다.
check_session_failure() {
    local status=$1 code=$2 csrf=$3 path actual jar="$root/OWNER.cookies"
    local headers="$root/session.headers" response="$root/session.json"
    local options
    for path in me refresh; do
        options=(-b "$jar" -o "$response" -D "$headers" -w '%{http_code}')
        if [[ $path == refresh ]]; then options+=(-X POST -H "X-XSRF-TOKEN: $csrf"); fi
        actual=$("${client[@]}" "${options[@]}" "$www/api/v1/auth/$path")
        [[ $actual == "$status" ]] || { echo "$path 기대 $status 실제 $actual" >&2; return 1; }
        jq -e --arg code "$code" '.code == $code' "$response" >/dev/null
        grep -qi '^cache-control: .*no-store' "$headers"
        if grep -Eqi '^set-cookie: __Host-baton-(access|refresh)=' "$headers"; then
            echo "$path 오류 응답이 로그인 쿠키를 변경했습니다." >&2
            return 1
        fi
    done
}

# Redis 응답 지연과 로그인 기록 유실을 따로 재현한다. 중간 실패 시 부모의 EXIT 트랩이 정리한다.
check_redis() {
    local csrf jar="$root/OWNER.cookies"
    csrf=$("${client[@]}" -fb "$jar" -c "$jar" "$www/api/v1/auth/csrf" | jq -er '.token')
    printf '%s\n' "$csrf" >> "$root/markers"
    paused_redis=$redis_id
    docker pause "$redis_id" >/dev/null
    check_session_failure 503 SERVICE_UNAVAILABLE "$csrf"
    docker unpause "$redis_id" >/dev/null
    paused_redis=
    check_accounts
    expect_post 200 auth/refresh '' -H "X-XSRF-TOKEN: $csrf" -b "$jar" -c "$jar"
    record_test_cookies "$jar"
    check_accounts
    echo 'Redis 일시 중단 시 조회·재발급 503, 복구 후 기존 로그인과 재발급 유지 확인'

    check_automatic_restart redis "$redis_id"
    check_session_failure 401 AUTH_LOGIN_REQUIRED "$csrf"
    login_test_member OWNER
    login_test_member INSTRUCTOR
    check_accounts
    echo 'Redis 재시작 후 기존 조회·재발급 401, 두 계정 재로그인 확인'
}

# 임시 볼륨에 실제로 쓴 두 회원의 ID와 역할은 복구 전후가 같아야 한다.
check_recovery() {
    [[ $app_project =~ ^baton-tls-[0-9a-f]{12}$ && $data_project == "$app_project-data" ]]
    [[ $root =~ ^/tmp/baton-https[.][a-zA-Z0-9]{8}$ && $BATON_POSTGRES_DATA_DIR == "$root/postgres" ]]
    assert_test_container "$backend_id" "$app_project" backend
    assert_test_container "$pg_id" "$data_project" postgres
    assert_test_container "$redis_id" "$data_project" redis
    check_automatic_restart backend "$backend_id"
    check_accounts
    check_automatic_restart postgres "$pg_id"
    check_accounts
    echo '백엔드와 PostgreSQL 복구 후 두 회원의 ID·역할과 기존 로그인 유지 확인'
    check_redis
    [[ $(app ps -q frontend) == "$frontend_id" ]]
    [[ $(docker inspect -f '{{.RestartCount}}' "$proxy_id" "$frontend_id") == $'0\n0' ]]
}
