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
    [[ $# == 1 && ( $1 == on || $1 == off ) ]] || exit 2
    lock_deployment 360
    [[ $bundle == "$(readlink -f "$home/current")" ]]
    server_context
    local sha previous=off
    read -r sha _ < "$home/state/frontend"
    [[ $sha =~ ^[0-9a-f]{40}$ ]]
    export BATON_FRONTEND_IMAGE="$registry/baton-frontend:$sha"
    # 가입 제어가 설치된 서버에서는 그 설정을 재사용한다.
    if declare -F read_signup_setting >/dev/null; then read_signup_setting; fi
    if [[ -e $home/enable-https ]]; then previous=on; fi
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

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then main_site "$@"; fi
