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
        "${client[@]}" -b "$root/OWNER.cookies" -o /dev/null -w '%{http_code}\n' "$www/api/v1/auth/me" || true
        sleep 0.25
    done
}

# 정상 전환과 실패 복구의 집계가 섞이지 않도록 매번 새 파일을 연다.
start_sampling() {
    touch "$root/sampling"
    sample_session 9>&- > "$root/samples" &
    session_sampler=$!
}

# curl의 연결 실패(000)도 표본에 포함한다. 쿠키와 응답 본문은 남기지 않는다.
finish_sampling() {
    rm "$root/sampling"
    wait "$session_sampler"
    session_sampler=
    awk -v phase="$1" '{n++; if ($0 != "200") errors++; if ($0=="502") bad++}
        END {printf "%s 로그인 HTTPS 요청 %d건, 실패 %d건, 502 %d건\n", phase, n, errors, bad
             exit(n<10 || errors>0)}' "$root/samples"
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

# 요청을 먼저 받은 worker가 남아 있는 동안 원래 백엔드가 유지되는지 별도 TLS 연결로 확인한다.
hold_request() {
    local attempt
    python3 -B "$bundle/scripts/tests/hold-request.py" "$root" "$BATON_TLS_PORT" "$1" 9>&- &
    holding_pid=$!
    for ((attempt=0; attempt<100; attempt++)); do
        [[ ! -f "$root/holding-$1" ]] || return 0
        kill -0 "$holding_pid" 2>/dev/null || return 1
        sleep 0.05
    done
    return 1
}

# 전환 확정 명령에서만 담당 파일 쓰기 직전·직후를 중단한다. 복구는 실제 배포 함수를 쓴다.
fail_handover() (
    local point=$1
    # 시험 스크립트는 서버 설치 묶음에 포함되지 않는다.
    route_state() {
        if [[ $1 != confirm ]]; then
            python3 -I -B "$bundle/scripts/bluegreen/routes.py" "$home" "$app_project" "$registry" "$@"
            return $?
        fi
        python3 -I -B - "$home" "$app_project" "$registry" "$point" <<'PY'
from pathlib import Path
import sys
from unittest.mock import patch

sys.path.insert(0, "infra/scripts/bluegreen")
import routes

home, project, registry, point = sys.argv[1:]
assert home.startswith("/tmp/baton-https.") and project.startswith("baton-tls-")
write = routes.atomic

def fault(path, data, mode=0o600):
    """실제 담당 전환에서 선택한 지점에 도달했을 때만 실패 표시를 남긴다."""
    if path != Path(home) / "state/jobs/owner":
        return write(path, data, mode)
    if point != "before":
        write(path, data, mode)
    if point == "before" or (point == "paused" and data == "paused-backend-blue\n") or (
            point == "assigned" and data == "backend-green\n"):
        (Path(home) / ("fault-" + point)).touch()
        raise OSError("격리 시험용 인계 중단")

with patch.object(routes, "atomic", side_effect=fault):
    routes.main(home, project, registry, "confirm")
PY
    }
    reject_route rollout backend "$first"
    [[ -f "$root/fault-$point" ]]
    route_state ready
    [[ $(route_state backend) == "backend-blue backend-green" ]]
    [[ $(cat "$state/jobs/owner") == backend-blue ]]
    check_accounts
    echo "담당 교체 중단 및 자동 복구 확인 ($point)"
)

# 새 담당이 확정된 뒤 정리 단계만 중단하면 다음 작업은 정리만 재개해야 한다.
interrupt_cleanup() (
    # 실제 잠금 안에서 정리 한 번만 거부한다.
    route_state() {
        if [[ $1 == cleanup ]]; then return 1; fi
        python3 -I -B "$bundle/scripts/bluegreen/routes.py" "$home" "$app_project" "$registry" "$@"
    }
    reject_route rollout backend "$first"
    [[ $(route_state status) == draining && $(cat "$state/jobs/owner") == backend-green ]]
    reject_route route_state backend
    [[ -n $(slot_app --profile slots ps -q backend-blue) ]]
    [[ -n $(slot_app --profile slots ps -q backend-green) ]]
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
    hold_request backend
    start_sampling
    rollout backend "$second" > "$root/rollout" || result=$?
    finish_sampling '정상 전환 중'
    [[ $result == 0 ]]
    wait "$holding_pid"
    holding_pid=
    echo '정상 전환 이전부터 처리 중인 HTTPS 요청 완료 확인'
    [[ $(grep -c "^BATON_MIGRATIONS_V1 $second OK " "$root/rollout") == 1 ]]
    [[ $(cat "$state/jobs/owner") == backend-blue ]]
    [[ -z $(app ps -aq backend) && $(app ps -q frontend) == "$frontend_id" ]]
    [[ $(slot_app ps -q nginx) == "$router" && $(data ps -q | sort) == "$data_ids" ]]
    jq -e --arg sha "$second" --arg old "$first" \
        '.active.backend.service == "backend-blue" and .active.backend.sha == $sha and
         .previous.backend.sha == $old and .active.frontend.sha == $old' "$state/bluegreen.json" >/dev/null
    route_state ready
    check_accounts
    check_monitor backend-blue frontend
    finish_social
    echo '원장·강사 세션, 구글 인증 취소와 재사용 거부, 담당·감시·이전 백엔드 자동 정리 확인'
    [[ $(route_state backend) == "backend-blue backend-green" ]]
    start_sampling
    # 새 경로로 전환한 직후 외부 검증이 실패하는 상황에서도 원래 버전으로 복귀해야 한다.
    (
        # 후보가 검증을 거쳐 전환 단계에 도달한 경우만 실패로 처리한다.
        probe_deployment() {
            hold_request backend-green || return 1
            touch "$root/after-reload"
            return 1
        }
        reject_route rollout backend "$first"
        [[ -f $root/after-reload ]]
        wait "$holding_pid"
    )
    route_state ready
    check_monitor backend-blue frontend
    check_accounts
    [[ $(cat "$state/jobs/owner") == backend-blue && $(slot_app ps -q nginx) == "$router" ]]
    [[ $(route_state backend) == "backend-blue backend-green" && -z $(slot_app --profile slots ps -aq backend-green) ]]
    echo '전환 후 장애 시 진행 중인 요청 완료, 마지막 정상 경로와 작업 담당 복귀, 실패한 후보 정리 확인'
    fail_handover before
    fail_handover paused
    fail_handover assigned
    finish_sampling '장애 주입 및 복귀 중'
    interrupt_cleanup
    recover_proxy
    route_state ready
    [[ $(route_state backend) == "backend-green backend-blue" ]]
    check_monitor backend-green frontend
    check_accounts
    echo '정리 재개 후 새 담당과 세션 유지 확인'
    rollout backend "$second" > "$root/redeploy"
    [[ $(route_state backend) == "backend-blue backend-green" ]]
    [[ $(slot_app ps -q nginx) == "$router" && $(data ps -q | sort) == "$data_ids" ]]
    [[ $(app ps -q frontend) == "$frontend_id" ]]
    check_accounts
    echo '반대 색상으로 재배포와 프록시·프론트·데이터 유지 확인'
}
