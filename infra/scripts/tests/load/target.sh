#!/bin/bash
# check-https.sh의 격리 검사와 테스트 계정 검증이 끝난 직후에만 호출한다.

# 임시 PostgreSQL의 소속과 마운트를 확인한 뒤 가상 회원만 추가한다.
seed_load_members() {
    local count=$1
    [[ $data_project == baton-tls-*-data && $BATON_SES_ENABLED == false ]]
    docker inspect "$pg_id" | jq -e --arg project "$data_project" --arg dir "$root/postgres" '
        .[0] | .Config.Labels["com.docker.compose.project"] == $project and
        any(.Mounts[]; .Destination == "/var/lib/postgresql" and
            (.Source == $dir or .Source == ("/private" + $dir)))' >/dev/null
    data exec -T postgres psql -Xq -U postgres -d baton -v ON_ERROR_STOP=1 -v members="$count" \
        < infra/scripts/tests/load/fixture.sql
}

# 일반 부하 시험은 기존의 독립된 실행 방법과 시간 제한을 유지한다.
serve_load_test() {
    local mode=$1 count=2 extra=(-f "$bundle/scripts/tests/load/site.yml")
    if [[ $mode == --load-local-full ]]; then
        count=100
    elif [[ $mode == --load-ec2 ]]; then
        [[ $base == /data && -f /run/baton-load-target ]]
        count=100
        extra+=(-f "$bundle/scripts/tests/load/private.yml")
    fi
    seed_load_members "$count"

    # .invalid 호스트를 임시 설정에만 허용한다. 프록시 전달·요청 제한은 원래 설정을 유지한다.
    sed -e 's/server_name www.baton26.kr;/server_name www.baton26.kr load.baton.invalid;/' \
        -e '/"8443:www.baton26.kr" 1;/a\
        "8443:load.baton.invalid" 1;
' "$bundle/scripts/https/nginx.conf" > "$root/load.conf"
    chmod 644 "$root/load.conf"
    export BATON_LOAD_CONF="$root/load.conf"
    app "${extra[@]}" up -d --wait --wait-timeout 90 --no-deps nginx
    app exec -T nginx nginx -t
    if [[ $mode == --load-local* ]]; then
        bash "$bundle/scripts/tests/load/run.sh" "${mode#--load-}" "$BATON_TLS_PORT"
    else
        # 공개 CA만 실행기에 전달한다. 종료 표식이 오지 않아도 20분 후 컨테이너를 정리한다.
        install -m 0644 "$root/ca.crt" /run/baton-load-ca.crt
        timeout 1200 bash -c 'until test -f /run/baton-load-done; do sleep 2; done'
    fi
    check_accounts
    echo '부하 시험 후 원장·강사 로그인 유지 확인'
}
