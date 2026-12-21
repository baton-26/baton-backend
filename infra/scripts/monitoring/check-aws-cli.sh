#!/bin/bash
# 설치할 서비스의 경로와 보호 옵션으로 AWS CLI v2를 시작한다. 계정이나 네트워크는 사용하지 않는다.
set -euo pipefail
cd "$(dirname "$0")"

# Snap 실행기는 보호된 홈과 권한 상승 차단 환경에서 실패할 수 있다.
# 서비스에서 필요한 설정만 읽고 ExecStart 등 다른 명령은 실행하지 않는다.
properties=()
service_path=
while IFS= read -r line; do
    case "$line" in
        Environment=PATH=*) service_path=${line#Environment=PATH=} ;;
        NoNewPrivileges=*|ProtectHome=*|ProtectSystem=*|PrivateTmp=*)
            properties+=("--property=$line")
            ;;
    esac
done < baton-monitoring.service

# 경로가 빠진 경우 설치 셸에서 우연히 찾은 프로그램으로 통과하지 않는다.
[[ -n $service_path ]] || { echo '감시 서비스에 PATH가 필요합니다.' >&2; exit 1; }
if ! systemd-run --quiet --wait --pipe --collect "${properties[@]}" \
    --setenv="PATH=$service_path" /usr/bin/env aws --version |
    grep -q '^aws-cli/2\.'; then
    echo '감시 서비스에서 AWS CLI v2를 시작할 수 없습니다. 실행 경로와 Snap 설치 상태를 확인하세요.' >&2
    exit 1
fi
