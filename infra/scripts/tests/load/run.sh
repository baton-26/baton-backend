#!/bin/bash
# 승인한 두 대상 외에는 실행하지 않는다. 셸이나 개인 k6 설정에서 프록시, 출력, 대상이 주입되지 않게 한다.
set -euo pipefail
umask 077
cd "$(dirname "$0")"
case "${1:-}" in
    local|local-full)
        [[ $# == 2 && $2 =~ ^[0-9]{4,5}$ && $2 -gt 1023 && $2 -lt 65536 ]]
        port=$2
        ;;
    ec2)
        [[ $# == 1 && -f /run/baton-load-runner && $(hostname -I) == *"10.74.3.11 "* ]]
        port=18443
        ;;
    *) exit 2 ;;
esac
[[ -s ${SSL_CERT_FILE:?} ]]
# k6는 구성 파일을 여러 번 읽으므로 파이프를 사용하지 않는다.
config=$(mktemp)
trap 'rm -f "$config"' EXIT
echo '{}' > "$config"
env -i PATH="$PATH" HOME="${HOME:-/tmp}" SSL_CERT_FILE="$SSL_CERT_FILE" NO_PROXY='*' \
    k6 run --quiet --no-usage-report --config "$config" -e MODE="$1" -e PORT="$port" scenario.js
