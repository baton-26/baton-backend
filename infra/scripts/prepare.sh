#!/bin/bash
# 운영자 SSM 설치 전용. 앱별 배포 문서에서는 이 파일을 호출하지 않는다.
set -euo pipefail
umask 077
home=/opt/baton
bundle=$(cd "$(dirname "$0")/.." && pwd -P)
[[ $# == 2 && $1 =~ ^[0-9]{12}$ && $2 =~ ^vol-[0-9a-f]{17}$ ]]
[[ "$bundle" == "$home"/versions/* ]]
# shellcheck source=runtime.sh
source "$bundle/scripts/runtime.sh"
lock_deployment 360
require_legacy_routes
/usr/local/sbin/baton-data check "$2"
export PATH=/usr/local/bin:/usr/bin:/bin:/snap/bin
command -v aws >/dev/null
command -v jq >/dev/null
# 검증기가 누락된 묶음으로 배포 도구를 교체하지 않는다.
command -v python3 >/dev/null
[[ -s "$bundle/scripts/migrations/verify.py" ]]
for file in routes.py compose.yml bridge.sh jobs.yml backend.sh; do
    [[ -s "$bundle/scripts/bluegreen/$file" && ! -L "$bundle/scripts/bluegreen/$file" ]]
done
bash -n "$bundle/scripts/bluegreen/bridge.sh"
bash -n "$bundle/scripts/bluegreen/backend.sh"
python3 -I -B -c 'import runpy, sys; runpy.run_path(sys.argv[1])["nginx_config"]()' "$bundle/scripts/bluegreen/routes.py"
python3 -I -B -c 'import runpy, sys; runpy.run_path(sys.argv[1])' "$bundle/scripts/migrations/verify.py"
[[ "$(aws sts get-caller-identity --region ap-northeast-2 --query Account --output text)" == "$1" ]]
install -d -m 0700 "$home/state"
if [[ -e "$home/target" ]]; then
    [[ "$(cat "$home/target")" == "$1 $2" ]]
else
    [[ ! -e "$home/current" ]]
    printf '%s %s\n' "$1" "$2" > "$home/target"
fi
server_context

if [[ -L "$home/current" ]]; then
    # 실행 중인 컨테이너는 그대로 둔다. 새 설정은 해당 앱을 배포할 때 적용한다.
    check_bundle_update "$home/current" "$bundle"
    [[ -s "$BATON_POSTGRES_DATA_DIR/18/docker/PG_VERSION" ]]
    # 실행 중인 프록시의 마운트와 새 묶음이 어긋나지 않도록 공통 잠금 안에서 검사한다.
    if [[ -f "$home/enable-https" ]]; then
        for name in compose.yml nginx.conf; do
            cmp "$home/current/scripts/https/$name" "$bundle/scripts/https/$name"
        done
    fi
else
    # 이미 사용 중인 서버에 덮어쓰거나 비어 있지 않은 DB를 자동으로 초기화하지 않는다.
    contents=$(ls -A "$BATON_POSTGRES_DATA_DIR")
    existing=$(docker ps -aq)
    [[ -z "$contents$existing" ]] || { echo "기존 데이터나 컨테이너를 확인하세요." >&2; exit 1; }
    read_secret BATON_POSTGRES_ADMIN_PASSWORD
    read_secret BATON_DB_PASSWORD
    read_secret BATON_REDIS_PASSWORD
    start_base
fi

# 명령 처리 중에 설정이 섞이지 않도록 준비가 끝난 버전으로 한 번에 전환한다.
ln -s "$bundle" "$home/next.$$"
mv -Tf "$home/next.$$" "$home/current"
echo "배포 도구 준비 완료"
