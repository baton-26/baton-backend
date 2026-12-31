#!/bin/bash
# check-https.sh가 만든 로컬 태그 외에는 사용하지 않는다.
fetch_image() {
    [[ $registry == "$app_project.invalid" && $1 == "$registry/baton-frontend:"* ]] &&
        docker image inspect "$1" >/dev/null
}

# 브라우저는 가상 DB의 원장 계정으로만 로그인한다. 프로필과 인증서 신뢰 설정을 공유하지 않는다.
open_draft() {
    local pin attempt
    data exec -T postgres psql -qAt -U postgres -d baton -v ON_ERROR_STOP=1 <<'SQL'
INSERT INTO academy (id,owner_id,region_id,alias,name,name_key,address,verification_status,created_at,updated_at)
SELECT gen_random_uuid(),id,'4719010100','모의학원','시험학원','시험학원','시험 전용 장소','APPROVED',now(),now()
FROM account WHERE role='OWNER' AND lower(email)='owner@example.test';
SQL
    pin=$(openssl x509 -in "$root/first/fullchain.pem" -pubkey -noout | openssl pkey -pubin -outform DER |
        openssl dgst -sha256 -binary | openssl base64 -A)
    python3 -B "$bundle/scripts/tests/frontend-browser.py" "$root" "$BATON_TLS_PORT" "$first" "$second" "$pin" 9>&- &
    browser_pid=$!
    for ((attempt=0; attempt<450; attempt++)); do
        if [[ -f $root/browser-ready ]]; then return 0; fi
        kill -0 "$browser_pid" 2>/dev/null || return 1
        sleep 0.1
    done
    return 1
}

# 프론트 문서를 새 TLS 연결로 계속 받는다. 전환 실패도 정상으로 집계하지 않는다.
sample_frontend() {
    while [[ -f $root/sampling ]]; do
        "${client[@]}" -o /dev/null -w '%{http_code}\n' "$www/" || true
        sleep 0.2
    done
}

# 전환이 실제로 끝난 경우에만 검사 실패를 주입한다. 원래 경로와 SHA 이력을 함께 대조한다.
fail_frontend() (
    # 이 함수는 서브셸에서만 바꾼다. 복귀 시 실행되는 HTTPS 검사는 그대로 유지한다.
    probe_deployment() {
        [[ $1 == frontend && $(slot_app exec -T nginx wget -qO- http://127.0.0.1:8083/) == "backend frontend-blue" ]] ||
            return 1
        touch "$root/failed-after-switch"
        return 1
    }
    reject_route rollout frontend "$first"
    [[ -f $root/failed-after-switch && -z $(slot_app --profile slots ps -aq frontend-blue) ]]
    jq -e --arg current "$second" --arg prior "$first" '
        .phase == "ready" and .active.frontend.sha == $current and
        .active.frontend.service == "frontend-green" and .previous.frontend.sha == $prior' "$state/bluegreen.json" >/dev/null
    route_state ready
)

# 외부에 공개하지 않은 프론트 전용 경로에서 공고 단건 조회만 전달해야 한다.
check_board_origin() {
    slot_app --profile slots exec -T "$1" node --input-type=module - <<'JS'
const origin = process.env.BATON_BOARD_API_ORIGIN;
const request = { redirect: "error", signal: AbortSignal.timeout(8000) };
const path = origin + "/api/v1/public-jobs/999999";
const detail = await fetch(path, request);
if (detail.status !== 404 || (await detail.json()).code !== "RESOURCE_NOT_FOUND") process.exit(1);
const denied = await fetch(path, { ...request, method: "POST" });
const privatePage = await fetch(origin + "/api/v1/auth/me", request);
if (denied.status !== 403 || privatePage.status !== 404) process.exit(1);
JS
}

# 같은 SHA로 최초 이전, green 전환, 의도한 실패와 복귀, blue 재전환과 직전 슬롯 정리를 검증한다.
check_frontend_bluegreen() {
    local router bad prior
    check_lock
    install_proxy
    router=$(slot_app ps -q nginx)
    reject_route route_state backend
    touch "$root/sampling"
    sample_frontend 9>&- > "$root/samples" &
    session_sampler=$!
    rollout frontend "$first"
    [[ -z $(app ps -aq frontend) && $(route_state backend) == "backend backend-blue" ]]
    jq -e --arg last "$last" '.previous.frontend.sha == $last and .active.frontend.compat == null' \
        "$state/bluegreen.json" >/dev/null
    prior=$(slot_app --profile slots ps -q frontend-blue)
    [[ $prior =~ ^[a-f0-9]{64}$ ]]
    check_board_origin frontend-blue
    echo '동일 SHA 최초 이전 및 내부 공고 조회·기타 경로 차단 확인'
    open_draft
    rollout frontend "$second"
    slot_app --profile slots exec -T frontend-green find .next/static -type f | sed 's|^\.next/|/_next/|' > "$root/current-files"
    [[ -s $root/current-files ]]
    touch "$root/switched"
    wait "$browser_pid"
    browser_pid=
    check_accounts
    check_monitor backend frontend-green
    check_board_origin frontend-green
    [[ $(slot_app --profile slots ps -q frontend-blue) == "$prior" ]]
    [[ $(data exec -T postgres psql -qAt -U postgres -d baton -c "SELECT count(*) FROM job_request WHERE status='DRAFT'") == 1 ]]
    # 잘못된 라벨로 재태깅해도 보존 중인 화면을 먼저 지우면 안 된다.
    bad=$registry/baton-frontend:$last
    docker tag "$BATON_FRONTEND_IMAGE" "$bad"
    slot_images+=("$bad")
    reject_route rollout frontend "$last"
    [[ $(slot_app --profile slots ps -q frontend-blue) == "$prior" ]]
    [[ $("${client[@]}" -o /dev/null -w '%{http_code}' -H "x-deployment-id: $last" -H 'Next-Action: stale' -d '' "$www/") == 409 ]]
    fail_frontend
    check_accounts
    check_monitor backend frontend-green
    echo '전환 후 실패한 프론트만 회수하고 정상 화면과 로그인 세션 유지 확인'
    rollout frontend "$first"
    check_monitor backend frontend-blue
    route_state retire
    route_state ready
    [[ -z $(slot_app --profile slots ps -aq frontend-green) && -z $(app ps -aq frontend) ]]
    [[ $(slot_app ps -q nginx) == "$router" && $(app ps -q backend) == "$backend_id" ]]
    [[ $(data ps -q | sort) == "$data_ids" && $(cat "$state/jobs/owner") == backend ]]
    [[ $(route_state backend) == "backend backend-blue" ]]
    check_accounts
    rm "$root/sampling"
    wait "$session_sampler"
    session_sampler=
    awk '{n++; if ($0!="200") errors++; if ($0=="502") bad++}
        END {printf "프론트 HTTPS 요청 %d건, 실패 %d건, 502 %d건\n", n, errors, bad
             exit(n<10 || errors>0)}' "$root/samples"
    echo '프론트 양방향 전환과 직전 화면 분리, 백엔드·정기 작업·DB·Redis·프록시 유지 확인'
}
