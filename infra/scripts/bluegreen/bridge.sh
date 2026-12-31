#!/bin/bash
# 관리자용 최초 Nginx 이전, 원복, 직전 프론트 정리와 중단 복구를 담당한다.
set -euo pipefail
umask 077

# HTTPS와 공개 포트 설정을 먼저 적용한 뒤 프록시 및 슬롯 정의만 덧붙인다.
slot_app() (
    [[ -f $home/enable-https && ! -L $home/enable-https ]] || return 1
    export BATON_ROUTE_DIR="$home/state/routes"
    unset NAVER_SITE_VERIFICATION
    app -f "$bundle/scripts/bluegreen/compose.yml" "$@"
)

# 원래 설정으로 되돌리는 경우도 기존 프록시가 이미 정상이라면 다시 만들지 않는다.
restore_proxy() {
    route_state restore || return 1
    if route_state restored 2>/dev/null; then return 0; fi
    app run --rm --no-deps --pull never --entrypoint nginx nginx -t || return 1
    app up -d --no-deps --pull never --force-recreate --wait --wait-timeout 60 nginx || return 1
    route_state restored
}

# 최초 연결은 읽기 전용 마운트가 바뀌므로 Nginx만 다시 만든다. 두 앱과 데이터는 계속 실행한다.
install_proxy() {
    route_state prepare || return 1
    if slot_app run --rm --no-deps --pull never --entrypoint nginx nginx -t &&
        slot_app up -d --no-deps --pull never --force-recreate --wait --wait-timeout 60 nginx &&
        route_state confirm; then
        return 0
    fi
    echo '프록시 이전 실패. 기존 설정을 확인하고 원복합니다.' >&2
    restore_proxy || echo '원복 미완료. 전환 기록과 실행 상태를 점검하세요.' >&2
    return 1
}

# 미확정 작업은 보수적으로 마지막 정상 상태로 되돌린다. 손상된 기록은 추측하지 않는다.
recover_proxy() {
    local phase
    phase=$(route_state status) || return 1
    case "$phase" in
        installing|restoring) restore_proxy ;;
        switching)
            route_state recover || return 1
            phase=$(route_state status) || return 1
            if [[ $phase == draining ]]; then route_state cleanup; else [[ $phase == ready ]]; fi
            ;;
        detaching) route_state retire ;;
        draining) route_state resume ;;
        ready) route_state ready ;;
        *) return 1 ;;
    esac
}

# 초기 담당 설정과 프록시 이전에는 기존 도구와 같은 서버·디스크 검증을 거친다.
main_bridge() {
    [[ $# == 1 && $1 =~ ^(jobs|install|restore|recover|check|retire)$ ]] || return 2
    export PATH=/usr/local/bin:/usr/bin:/bin:/snap/bin
    home=/opt/baton
    bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
    source "$bundle/scripts/runtime.sh"
    lock_deployment 360
    [[ $bundle == "$(readlink -f "$home/current")" && -f $home/enable-https && ! -L $home/enable-https ]]
    server_context
    case "$1" in
        jobs) require_legacy_routes && route_state jobs ;;
        install) install_proxy ;;
        restore) restore_proxy ;;
        retire) route_state retire ;;
        recover) recover_proxy ;;
        check) route_state ready ;;
    esac
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then main_bridge "$@"; fi
