#!/bin/bash
# 운영자 전용. 데이터·백엔드는 건드리지 않고 기존 프런트 이미지와 Nginx만 교체한다.
set -euo pipefail
umask 077
home=/opt/baton
bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
source "$bundle/scripts/runtime.sh"
source "$bundle/scripts/deploy.sh"

# 새 설정을 먼저 검사한다. 마커 변경 이후 실패하면 원래 모드로 다시 만든다.
switch_site() {
    local mode=$1
    if [[ $mode == on ]]; then
        touch "$home/enable-https" || return 1
        app run --rm --no-deps --pull never --entrypoint nginx nginx -t || return 1
    else
        rm -f "$home/enable-https" || return 1
    fi
    app up -d --no-deps --pull never --wait --wait-timeout 100 --force-recreate frontend nginx || return 1
    app exec -T nginx nginx -t || return 1
    verify_image frontend "$BATON_FRONTEND_IMAGE" || return 1
    probe frontend || return 1
    if [[ $mode == on ]]; then
        bash "$bundle/scripts/https/probe.sh" all "$home/state/google-site-verification" || return 1
    fi
}

# 같은 서버에서 다른 배포와 섞이지 않도록 정상 버전 및 실행 중인 이미지까지 대조한다.
main_site() {
    [[ $# == 1 && $1 =~ ^(on|off|public|private)$ ]] || exit 2
    lock_deployment 360
    require_legacy_routes
    [[ $bundle == "$(readlink -f "$home/current")" ]]
    server_context
    local sha previous=off
    read -r sha _ < "$home/state/frontend"
    [[ $sha =~ ^[0-9a-f]{40}$ ]]
    export BATON_FRONTEND_IMAGE="$registry/baton-frontend:$sha"
    # 가입 제어가 설치된 서버에서는 그 설정을 재사용한다.
    if declare -F read_signup_setting >/dev/null; then read_signup_setting; fi
    if [[ -e $home/enable-https ]]; then previous=on; fi
    if [[ $1 == public || $1 == private ]]; then
        [[ $previous == on ]]
        switch_web_ports "$1"
        return
    fi
    [[ $1 != off || ! -e $home/enable-public-web ]] || { echo '먼저 private으로 복귀하세요.' >&2; return 1; }
    if [[ $1 == on ]]; then
        # 인증서나 검색 인증값이 없으면 기존 컨테이너와 표시 파일을 바꾸지 않는다.
        [[ -s $BATON_TLS_DIR/site.pem ]]
        [[ $(cat "$home/state/google-site-verification") =~ ^[A-Za-z0-9_-]{20,128}$ ]]
        verify_image frontend "$BATON_FRONTEND_IMAGE"
    else
        # 인증 파일이 손상된 경우에도 이미 검증된 이미지로 복귀할 수 있어야 한다.
        docker image inspect "$BATON_FRONTEND_IMAGE" >/dev/null
    fi
    if [[ $previous == "$1" ]]; then
        if [[ $previous == on ]]; then bash "$bundle/scripts/https/probe.sh"; fi
        return 0
    fi
    if ! switch_site "$1"; then
        echo '전환 실패. 이전 설정으로 복귀합니다.' >&2
        switch_site "$previous" || echo '복귀 실패. 운영자 점검 필요.' >&2
        return 1
    fi
}

# 외부 포트는 기존 HTTPS와 가입 차단을 확인한 뒤에만 연다. 실패 시 내부 포트로 복구한다.
switch_web_ports() {
    local flag="$home/enable-public-web"
    [[ -f $home/enable-https && ! -L $home/enable-https && ! -L $flag ]] || return 1
    if [[ $1 == private ]]; then
        rm -f "$flag" || return 1
        switch_site on
        return
    fi
    [[ $1 == public && ! -e $flag && -f $home/state/naver-site-verification &&
        ! -L $home/state/naver-site-verification && $BATON_SIGNUP_ENABLED == false ]] || return 1
    # 운영자 표시 파일과 이미 떠 있는 두 앱의 실제 가입 설정이 모두 일치해야 한다.
    local service
    for service in backend frontend; do
        docker inspect --format '{{json .Config.Env}}' "$(app ps -q "$service")" |
            jq -e '[.[] | select(startswith("BATON_SIGNUP_ENABLED="))] == ["BATON_SIGNUP_ENABLED=false"]' >/dev/null || return 1
    done
    touch "$flag" || return 1
    if ! switch_site on; then
        rm -f "$flag"
        switch_site on || echo '내부 HTTPS 복구 실패. 보안 그룹 수신을 차단하세요.' >&2
        return 1
    fi
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then main_site "$@"; fi
