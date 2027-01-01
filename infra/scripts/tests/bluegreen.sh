#!/bin/bash
# check-https.sh가 이미 분리한 Docker 프로젝트, 임시 DB, 단기 인증서만 쓴다.
source "$bundle/scripts/bluegreen/bridge.sh"

# macOS에 flock 명령이 없으면 동일한 열린 파일에 POSIX 잠금을 잡는다.
if ! command -v flock >/dev/null; then
    flock() {
        python3 -c 'import fcntl; fcntl.flock(9, fcntl.LOCK_EX | fcntl.LOCK_NB)'
    }
fi

# 기존 이미지에 이번 프로젝트에서만 쓰는 SHA 태그를 붙인다. 외부 레지스트리에 연결하지 않는다.
prepare_slot_images() {
    [[ $home == /tmp/baton-https.* && $app_project =~ ^baton-tls-[0-9a-f]{12}$ ]]
    # 외부 설정을 이어받아 실제 로그인이나 메일 작업이 켜지지 않게 한다.
    export BATON_GOOGLE_ENABLED=false BATON_KAKAO_ENABLED=false BATON_NAVER_ENABLED=false
    export BATON_GOOGLE_CLIENT_ID="" BATON_GOOGLE_CLIENT_SECRET="" BATON_KAKAO_CLIENT_ID="" BATON_KAKAO_CLIENT_SECRET=""
    export BATON_NAVER_CLIENT_ID="" BATON_NAVER_CLIENT_SECRET="" BATON_NOTIFICATION_EMAIL_ENABLED=false BATON_NOTIFICATION_EMAIL_SINCE=""
    registry="$app_project.invalid"
    first=$(openssl rand -hex 20)
    last=$(openssl rand -hex 20)
    second=$(openssl rand -hex 20)
    local service image sha
    if [[ -n ${2:-} ]]; then
        local label='{{index .Config.Labels "org.opencontainers.image.revision"}}'
        first=$(docker image inspect --format "$label" "$BATON_FRONTEND_IMAGE")
        second=$(docker image inspect --format "$label" "$2")
        [[ $first =~ ^[a-f0-9]{40}$ && $second =~ ^[a-f0-9]{40}$ && $first != "$second" ]] ||
            { echo '서로 다른 SHA로 만든 프론트 이미지가 필요합니다.' >&2; return 1; }
    fi
    if [[ -n ${1:-} ]]; then
        # 후보를 지정했다면 실행 파일이 실제로 다른 두 로컬 이미지를 비교한다.
        local previous next
        previous=$(docker image inspect --format '{{.Id}}' "$BATON_BACKEND_IMAGE")
        next=$(docker image inspect --format '{{.Id}}' "$1")
        [[ $previous != "$next" ]] || { echo '기존 버전과 다른 후보 이미지를 지정하세요.' >&2; return 1; }
    fi
    for service in backend frontend; do
        image=$BATON_BACKEND_IMAGE
        if [[ $service == frontend ]]; then image=$BATON_FRONTEND_IMAGE; fi
        for sha in "$first" "$second"; do
            if [[ $service == backend && $sha == "$second" && -n ${1:-} ]]; then image=$1; fi
            if [[ $service == frontend && $sha == "$second" && -n ${2:-} ]]; then image=$2; fi
            docker tag "$image" "$registry/baton-$service:$sha"
            slot_images+=("$registry/baton-$service:$sha")
        done
        record_success "$home/state/$service" "$first" "$last"
    done
    export BATON_BACKEND_IMAGE=$registry/baton-backend:$first BATON_FRONTEND_IMAGE=$registry/baton-frontend:$first
}

# 실패해야 하는 상태 전이가 성공하면 훈련을 중단한다.
reject_route() {
    if "$@" >/dev/null 2>&1; then
        echo "거부해야 하는 동작이 성공했습니다. $1" >&2
        exit 1
    fi
}

# 잔여 후보가 있더라도 실제 요청 경로와 일치하는 실행 ID를 선택해야 한다.
check_monitor() {
    python3 -B - "$app_project" "$(slot_app --profile slots ps -q "$1")" "$(slot_app --profile slots ps -q "$2")" <<'PY'
import sys
from unittest.mock import patch
sys.path.insert(0, "infra/scripts/monitoring")
import collector

project, backend, frontend = sys.argv[1:]
run = collector.run

def local_run(*args, **kwargs):
    """수집기의 고정 운영 프로젝트 이름만 이번 격리 프로젝트로 대응시킨다."""
    if args[:2] == ("docker", "ps"):
        rows = run(*args, "--filter", "label=com.docker.compose.project=" + project, **kwargs)
        return rows.replace(project.encode() + b" ", b"baton-app ")
    return run(*args, **kwargs)

with patch.object(collector, "run", side_effect=local_run):
    ids = collector.running_services()
    assert ids.get("backend") == backend and ids.get("frontend") == frontend, sorted(ids)
    health = collector.container_health(ids)
    assert health["BackendHealthy"] == health["FrontendHealthy"] == 1
PY
}

# 두 요청이 경합하면 두 번째 프로세스가 상태를 기록할 수 없어야 한다.
check_lock() {
    lock_deployment 5
    reject_route bash -c 'exec 9>"$1/deploy.lock"; python3 -c "import fcntl; fcntl.flock(9, fcntl.LOCK_EX | fcntl.LOCK_NB)"' _ "$home"
    reject_route bash -c 'exec 9>&-; python3 -I -B "$1" "$2" "$3" "$4" prepare' _ \
        "$bundle/scripts/bluegreen/routes.py" "$home" "$app_project" "$registry"
}

# 전환 명령을 실행하는 별도 프로세스만 강제 종료하고, 파일 잠금이 다음 호출에 넘어가는지 검사한다.
interrupt_transition() {
    local code=0
    exec 9>&-
    python3 -B - "$home" "$app_project" "$registry" "$first" <<'PY' || code=$?
import os
import signal
import sys
sys.path.insert(0, "infra/scripts/bluegreen")
import routes

home, project, registry, sha = sys.argv[1:]
assert home.startswith("/tmp/baton-https.") and project.startswith("baton-tls-")
with open(home + "/deploy.lock", "a") as lock:
    os.dup2(lock.fileno(), 9)
    routes.main(home, project, registry, "begin", "frontend", "frontend-blue", sha)
    routes.main(home, project, registry, "switch")
    os.kill(os.getpid(), signal.SIGKILL)
PY
    [[ $code == 137 ]]
    lock_deployment 5
    [[ $(route_state status) == switching ]]
}

# 호스트를 재부팅하지 않고 시험 프로젝트의 컨테이너를 모두 내렸다 올려 상태 파일로 복구한다.
restart_test_stack() {
    [[ $home == /tmp/baton-https.* && $app_project =~ ^baton-tls-[0-9a-f]{12}$ &&
       $data_project == "$app_project-data" ]]
    local apps=(nginx frontend backend backend-blue frontend-blue frontend-green)
    slot_app --profile slots stop "${apps[@]}"
    data stop
    data start --wait --wait-timeout 90
    slot_app --profile slots start --wait --wait-timeout 130 "${apps[@]}"
}

# 매회 새 전환 명령을 강제 종료한다. 복구가 직전 이력까지 보존해야 다음 회차를 시작한다.
check_interrupted_recovery() {
    local rounds=${BATON_RECOVERY_ROUNDS-1} round before
    [[ $rounds =~ ^([1-9]|10)$ ]] || { echo '복구 반복 횟수는 1~10만 허용합니다.' >&2; return 1; }
    before=$(jq -cS '{active, previous}' "$home/state/bluegreen.json")
    for ((round=1; round<=rounds; round++)); do
        interrupt_transition
        restart_test_stack
        check_monitor backend-blue frontend-blue
        recover_proxy
        check_monitor backend-blue frontend-green
        jq -e --argjson before "$before" '
            .phase == "ready" and .pending == null and ({active, previous} == $before)
        ' "$home/state/bluegreen.json" >/dev/null
        echo "명령 강제 종료와 전체 컨테이너 재기동 후 마지막 정상 쌍 복원 확인 ($round/$rounds)"
    done
}

# 최초 이전을 검증하고, 같은 이미지 재배포와 서로 독립적인 두 슬롯의 실제 IP까지 확인한다.
check_bluegreen() {
    check_lock
    local frontend_id router
    frontend_id=$(app ps -q frontend)
    require_legacy_routes
    # 원래 프록시가 유지된 채 이전 명령이 끊겼다면 불필요한 재생성 없이 복구한다.
    route_state prepare
    recover_proxy
    [[ $(app ps -q nginx) == "$proxy_id" ]]
    install_proxy
    router=$(slot_app ps -q nginx)
    [[ $router != "$proxy_id" && $(route_state status) == ready ]]
    reject_route require_legacy_routes
    reject_route route_state prepare
    # 상태 파일만 사라져도 실행 중인 전환용 프록시가 기존 배포를 막는다.
    mv "$home/state/bluegreen.json" "$root/saved.json"
    reject_route require_legacy_routes
    mv "$root/saved.json" "$home/state/bluegreen.json"
    route_state certificate
    check_monitor backend frontend
    echo '최초 프록시 이전과 기존 배포 차단, 기존 앱 감시 확인'
    slot_app --profile slots config --format json | jq -e '.services |
        . as $s | ["backend-blue","backend-green","frontend-blue","frontend-green"] |
        all(.[]; . as $name | split("-")[0] as $app |
            ($s[$name].environment | del(.BATON_SCHEDULER_SLOT, .BATON_BOARD_API_ORIGIN)) ==
                ($s[$app].environment | del(.BATON_SCHEDULER_SLOT)) and
            ($app != "frontend" or $s[$name].environment.BATON_BOARD_API_ORIGIN == "http://nginx:8084") and
            ($app != "backend" or $s[$name].environment.BATON_SCHEDULER_SLOT == $name) and
            $s[$name].networks == $s[$app].networks and
            $s[$name].ports == null)' >/dev/null
    slot_app up -d --no-deps --pull never --wait --wait-timeout 130 frontend-blue backend-blue
    check_monitor backend frontend
    reject_route route_state begin backend backend-blue "$second"
    route_state begin frontend frontend-blue "$first"
    reject_route route_state begin backend backend-blue "$first"
    reject_route route_state certificate
    route_state switch
    route_state confirm
    check_monitor backend frontend-blue
    jq -e --arg last "$last" '.previous.frontend.sha == $last' "$home/state/bluegreen.json" >/dev/null
    echo '같은 SHA 전환, 직전 이력 보존, 중복 요청과 인증서 갱신 차단 확인'
    route_state begin backend backend-blue "$first"
    route_state switch
    route_state confirm
    check_monitor backend-blue frontend-blue
    export BATON_FRONTEND_IMAGE=$registry/baton-frontend:$second
    slot_app up -d --no-deps --pull never --wait --wait-timeout 70 frontend-green
    route_state begin frontend frontend-green "$second"
    route_state switch
    route_state confirm
    check_monitor backend-blue frontend-green
    jq -e --arg old "$first" '.previous.frontend.sha == $old and .active.backend.sha == $old' \
        "$home/state/bluegreen.json" >/dev/null
    reject_route restore_proxy
    echo '백엔드·프론트 독립 라우팅과 잘못된 프록시 원복 거부 확인'
    # 신호 전과 직후에 명령이 끊기고 Docker가 프록시를 다시 시작한 경우를 각각 재현한다.
    route_state begin frontend frontend-blue "$first"
    recover_proxy
    check_monitor backend-blue frontend-green
    check_interrupted_recovery
    # 기존 두 서비스로 먼저 되돌린 뒤에만 단일 서비스 배포를 허용한다.
    local service
    for service in backend frontend; do
        route_state begin "$service" "$service" "$first"
        route_state switch
        route_state confirm
    done
    [[ $(slot_app ps -q nginx) == "$router" ]]
    route_state certificate
    # 실제 인증서 교체 시에도 새 설정 파일과 같은 Nginx 인스턴스를 사용한다.
    activate_pair "$root/second.pem"
    serving "$root/second/fullchain.pem"
    echo '색상 슬롯 설정에서 Nginx 교체 없이 시험 인증서 갱신 확인'
    [[ $(slot_app ps -q nginx) == "$router" ]]
    restore_proxy
    require_legacy_routes
    [[ $(app ps -q backend) == "$backend_id" && $(app ps -q frontend) == "$frontend_id" ]]
    [[ $(data ps -q | sort) == "$data_ids" ]]
    check_monitor backend frontend
    echo '프록시만 원복, 기존 앱과 데이터 컨테이너 ID 유지 확인'
}
