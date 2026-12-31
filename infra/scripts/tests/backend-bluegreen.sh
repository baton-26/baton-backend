#!/bin/bash
# check-https.sh가 격리한 프로젝트의 가상 계정, 임시 CA와 로컬 태그만 사용한다.
prepare_backend_test() {
    [[ $home == /tmp/baton-https.* && $registry == "$app_project.invalid" ]]
    state=$home/state
    touch "$home/enable-signup" "$home/enable-google-login"
    read_social_settings google
}

# 시험에서는 ECR이나 Parameter Store에 접속하지 않는다.
fetch_image() {
    [[ $1 == "$registry/baton-backend:"* ]] && docker image inspect "$1" >/dev/null
}

# 실제 자격 증명을 사용하지 않고 콜백의 state와 브라우저 연결만 확인한다.
social_parameter() {
    [[ $1 == BATON_GOOGLE_CLIENT_ID || $1 == BATON_GOOGLE_CLIENT_SECRET ]] || return 1
    echo local-google-test
}

# 제공자 URL은 열지 않는다. 응답 주소에서 일회용 state만 임시 파일에 보관한다.
begin_social() {
    local csrf
    csrf=$("${client[@]}" -fc "$root/social.cookies" "$www/api/v1/auth/csrf" | jq -er .token)
    "${client[@]}" -fb "$root/social.cookies" -c "$root/social.cookies" \
        -H "X-XSRF-TOKEN: $csrf" -H 'Content-Type: application/json' --data '{}' \
        "$www/api/v1/auth/social/google/start" |
        python3 -c 'import json, sys, urllib.parse as u
url = u.urlsplit(json.load(sys.stdin)["authorizationUrl"])
assert url.hostname == "accounts.google.com"
print(u.parse_qs(url.query)["state"][0])' > "$root/social-state"
    [[ -s $root/social-state ]]
}

# 같은 쿠키로 두 번 돌아와도 취소로 인정하는 것은 첫 요청 한 번뿐이다.
finish_social() {
    local expected response
    for expected in cancelled failed; do
        response=$("${client[@]}" -b "$root/social.cookies" -H 'Accept: text/html' -G \
            --data-urlencode "state=$(cat "$root/social-state")" --data-urlencode error=access_denied \
            -o /dev/null -w '%{http_code} %{redirect_url}' "$www/api/v1/auth/social/google/callback")
        [[ $response == "303 $www/auth#action=social-error&reason=$expected" ]]
    done
}

# 성능 시험과 분리한 연속성 검사다. 매번 새 HTTPS 연결을 사용하고 응답 코드를 제외한 정보는 버린다.
sample_session() {
    while [[ -f $root/sampling ]]; do
        "${client[@]}" -b "$root/OWNER.cookies" -o /dev/null -w '%{http_code}\n' "$www/api/v1/auth/me" ||
            echo 'connection-error'
        sleep 0.25
    done
}

# 실제 마이그레이션 검증 직전 실패를 주입해 요청이 잘못된 후보로 넘어가지 않았는지 본다.
fail_candidate() (
    # 후보가 살아 있을 때 실제 연결은 여전히 기존 서비스인지 확인하고 오류를 반환한다.
    verify_migrations() {
        [[ $2 == backend-blue && $(cat "$state/jobs/owner") == backend ]] || return 1
        check_monitor backend frontend || return 1
        touch "$root/checked-candidate"
        return 1
    }
    reject_route rollout backend "$second"
    [[ -f $root/checked-candidate && -z $(slot_app --profile slots ps -aq backend-blue) ]]
    route_state ready
    check_accounts
)

# 잠금을 보유한 실제 배포 함수로 검사한다. 검증 전후 기존 Nginx·데이터·프론트는 같은 ID여야 한다.
check_backend_bluegreen() {
    local router result=0
    check_lock
    install_proxy
    router=$(slot_app ps -q nginx)
    fail_candidate
    echo '후보 DB 검사 실패 시 기존 경로·세션 유지 및 후보 제거 확인'
    begin_social
    touch "$root/sampling"
    sample_session 9>&- > "$root/samples" &
    session_sampler=$!
    rollout backend "$second" > "$root/rollout" || result=$?
    rm "$root/sampling"
    wait "$session_sampler"
    session_sampler=
    awk '{n++; if ($0 != "200") errors++}
        END {printf "전환 중 로그인 HTTPS 요청 %d건, 실패 %d건\n", n, errors; exit(n<10 || errors>0)}' "$root/samples"
    [[ $result == 0 ]]
    [[ $(grep -c "^BATON_MIGRATIONS_V1 $second OK " "$root/rollout") == 1 ]]
    [[ $(cat "$state/jobs/owner") == backend-blue ]]
    [[ $(app ps -q backend) == "$backend_id" && $(app ps -q frontend) == "$frontend_id" ]]
    [[ $(slot_app ps -q nginx) == "$router" && $(data ps -q | sort) == "$data_ids" ]]
    jq -e --arg sha "$second" --arg old "$first" \
        '.active.backend.service == "backend-blue" and .active.backend.sha == $sha and
         .previous.backend.sha == $old and .active.frontend.sha == $old' "$state/bluegreen.json" >/dev/null
    route_state ready
    check_accounts
    check_monitor backend-blue frontend
    finish_social
    echo '원장·강사 세션, 구글 인증 취소와 재사용 거부, 담당·감시·기존 컨테이너 유지 확인'
    reject_route route_state backend
    # 이 격리 시험에서 발생시킨 요청이 모두 끝났다. 첫 컨테이너만 정리해 두 번째 전환을 준비한다.
    [[ $app_project =~ ^baton-tls-[0-9a-f]{12}$ && $(app ps -q backend) == "$backend_id" ]]
    app stop -t 15 backend
    app rm -f backend
    # 새 경로로 전환한 직후 외부 검증이 실패하는 상황에서도 원래 버전으로 복귀해야 한다.
    (
        # 후보가 검증을 거쳐 전환 단계에 도달한 경우만 실패로 처리한다.
        probe_deployment() {
            touch "$root/after-reload"
            return 1
        }
        reject_route rollout backend "$first"
        [[ -f $root/after-reload ]]
    )
    route_state ready
    check_monitor backend-blue frontend
    check_accounts
    [[ $(cat "$state/jobs/owner") == backend-blue && $(slot_app ps -q nginx) == "$router" ]]
    # 요청이 남았을 수 있는 버전을 후속 배포가 덮어쓰지 않는다.
    reject_route route_state backend
    echo '전환 후 장애 시 마지막 정상 경로와 작업 담당 복귀, 남은 슬롯 덮어쓰기 거부 확인'
}
