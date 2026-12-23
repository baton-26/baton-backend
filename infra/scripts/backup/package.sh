#!/bin/bash
# 검토한 Git 커밋의 최초 설치 파일만 SSM 파라미터로 만든다. 이 스크립트는 AWS를 호출하지 않는다.
set -euo pipefail
cd "$(dirname "$0")/../../.."
[[ $# == 3 && $1 =~ ^[0-9]{12}$ && $2 =~ ^i-[0-9a-f]{17}$ && $3 =~ ^vol-[0-9a-f]{17}$ ]] || exit 2
git diff --quiet HEAD -- infra/scripts/backup
payload=$(git archive --format=tar HEAD:infra/scripts/backup -- \
    install.sh write-units.sh notify.sh postgres.py server.py storage.py | gzip -n | base64 | tr -d '\n')
digest=$(printf '%s' "$payload" | shasum -a 256 | cut -d' ' -f1)
{
    printf '#!/bin/bash\nset -euo pipefail\numask 077\n'
    printf 'set -- %s %s %s %s %s\n' "$1" "$2" "$3" "$digest" "$payload"
    cat <<'SERVER'
test "$(cat /var/lib/cloud/data/instance-id)" = "$2"
test "$(cat /opt/baton/target)" = "$1 $3"
test "$(printf '%s' "$5" | sha256sum | cut -d' ' -f1)" = "$4"
/usr/local/sbin/baton-data check "$3"
dest=$(mktemp -d /opt/baton/backup-install.XXXXXXXX)
printf '%s' "$5" | base64 -d | tar -xzf - -C "$dest"
bash "$dest/install.sh"
SERVER
} | jq -Rs '{commands:[.],executionTimeout:["900"]}'
