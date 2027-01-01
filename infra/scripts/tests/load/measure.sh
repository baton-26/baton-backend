#!/bin/bash
# 독립 실행기에서 고정한 시험 주소로만 부하를 보내고 측정 원문은 일회용 경로에 둔다.
set -euo pipefail
umask 077
cd "$(dirname "$0")"
[[ $# == 5 && -s ${SSL_CERT_FILE:?} && $3 =~ ^(2|10|50|100)$ && $4 =~ ^(deploy|rollback)$ ]]
mode=$1 port=$2 members=$3 output=$5
case $mode in
    local)
        [[ $port =~ ^[1-9][0-9]{3,4}$ && $port -gt 1023 && $port -lt 65536 ]]
        seconds=60
        [[ $4 == deploy ]] || seconds=100 ;;
    ec2)
        [[ $port == 18443 && -f /run/baton-load-runner && $(hostname -I) == *"10.74.3.11 "* ]]
        seconds=120
        [[ $4 == deploy ]] || seconds=180 ;;
    *) exit 2 ;;
esac
mkdir -m 0700 "$output"
echo '{}' > "$output/config"
# 실행자 설정과 프록시를 비우고 인증 헤더, 본문과 URL이 없는 코드 자체의 관측 행만 읽는다.
env -i PATH="$PATH" HOME="$output" SSL_CERT_FILE="$SSL_CERT_FILE" NO_PROXY='*' \
    k6 run --quiet --no-usage-report --config "$output/config" --log-format raw \
    --console-output "$output/events" -e MODE="$mode" -e PORT="$port" \
    -e MEMBERS="$members" -e SECONDS="$seconds" compare.js > "$output/summary"
python3 -B results.py "$output" "$seconds" "$members" > "$output/report.tmp"
mv "$output/report.tmp" "$output/report"
