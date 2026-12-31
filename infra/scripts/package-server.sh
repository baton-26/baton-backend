#!/bin/bash
# 운영자 전용. 검토한 Git 커밋의 허용 파일만 담은 SSM 실행 파라미터를 표준 출력에 만든다.
# AWS 호출은 하지 않는다. 대상 계정, EC2, 데이터 볼륨은 terraform output과 직접 대조한다.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ $# == 3 && $1 =~ ^[0-9]{12}$ && $2 =~ ^i-[0-9a-f]{17}$ && $3 =~ ^vol-[0-9a-f]{17}$ ]] || exit 2
files=(docker/compose.app.yml docker/compose.data.yml docker/init-local.sql nginx/nginx.conf
       scripts/prepare.sh scripts/runtime.sh scripts/deploy.sh scripts/migrations/verify.py
       scripts/bluegreen/bridge.sh scripts/bluegreen/routes.py scripts/bluegreen/compose.yml
       scripts/bluegreen/jobs.yml scripts/bluegreen/rollout.sh
       scripts/https/compose.yml scripts/https/nginx.conf scripts/https/site.sh
       scripts/https/certificate.sh scripts/https/probe.sh scripts/https/search.yml scripts/https/public.yml)
git diff --quiet HEAD -- infra/scripts infra/nginx infra/docker || {
    echo "커밋과 다른 배포 설정이 있습니다." >&2
    exit 1
}
revision=$(git rev-parse HEAD)
# 단일 SSM 명령의 크기 제한을 넘기지 않도록 설치 도구만 xz로 압축한다.
payload=$(git archive --format=tar "$revision:infra" -- "${files[@]}" | xz -c | base64 | tr -d '\n')
(( ${#payload} < 48000 )) || { echo '설치 묶음이 SSM 전달 크기를 넘습니다.' >&2; exit 1; }
digest=$(printf '%s' "$payload" | shasum -a 256 | cut -d' ' -f1)

# 임시 경로와 압축 무결성부터 확인한다. 실행에 필요한 값을 고정해 서버에서 임의 입력을 해석하지 않는다.
{
    printf '#!/bin/bash\nset -euo pipefail\numask 077\n'
    printf 'set -- %s %s %s %s %s %s\n' "$1" "$2" "$3" "$revision" "$digest" "$payload"
    cat <<'SERVER'
test "$(cat /var/lib/cloud/data/instance-id)" = "$2"
test "$(printf '%s' "$6" | sha256sum | cut -d' ' -f1)" = "$5"
/usr/local/sbin/baton-data check "$3"
install -d -m 0700 /opt/baton/versions
dest=$(mktemp -d "/opt/baton/versions/$4.XXXXXXXX")
printf '%s' "$6" | base64 -d | tar -xJf - -C "$dest"
chmod 0755 "$dest/scripts/deploy.sh"
chmod 0644 "$dest/nginx/nginx.conf" "$dest/docker/init-local.sql" "$dest/scripts/https/nginx.conf"
exec /bin/bash "$dest/scripts/prepare.sh" "$1" "$3"
SERVER
} | jq -Rs '{commands:[.],executionTimeout:["900"]}'
