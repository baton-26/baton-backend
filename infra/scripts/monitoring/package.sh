#!/bin/bash
# 검토한 커밋에서 설치와 실행에 필요한 파일만 SSM 입력으로 만든다. 로컬에서는 AWS를 호출하지 않는다.
set -euo pipefail
cd "$(dirname "$0")/../../.."
# macOS Bash 3.2에서는 [[ ]]의 실패만으로 set -e가 종료되지 않는다.
[[ $# == 3 && $1 =~ ^[0-9]{12}$ && $2 =~ ^i-[0-9a-f]{17}$ && $3 =~ ^vol-[0-9a-f]{17}$ ]] || exit 2
git diff --quiet HEAD -- infra/scripts/monitoring
payload=$(git archive --format=tar HEAD:infra/scripts/monitoring -- \
    install.sh check-aws-cli.sh collector.py baton-monitoring.service baton-monitoring.timer | gzip -n | base64 | tr -d '\n')
digest=$(printf '%s' "$payload" | shasum -a 256 | cut -d' ' -f1)
{
    printf '#!/bin/bash\nset -euo pipefail\numask 077\n'
    printf 'set -- %s %s %s %s %s\n' "$1" "$2" "$3" "$digest" "$payload"
    cat <<'SERVER'
test "$(cat /var/lib/cloud/data/instance-id)" = "$2"
test "$(cat /opt/baton/target)" = "$1 $3"
test "$(printf '%s' "$5" | sha256sum | cut -d' ' -f1)" = "$4"
/usr/local/sbin/baton-data check "$3"
staging=$(mktemp -d /opt/baton/monitoring-install.XXXXXXXX)
trap 'rm -rf -- "$staging"' EXIT
printf '%s' "$5" | base64 -d | tar -xzf - -C "$staging"
bash "$staging/install.sh"
SERVER
} | jq -Rs '{commands:[.],executionTimeout:["300"]}'
