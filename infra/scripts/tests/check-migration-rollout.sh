#!/bin/bash
# 네트워크와 Docker 대신 호출 순서를 기록한다. 정상 버전 파일은 실제 배포 함수로 검사한다.
set -euo pipefail
cd "$(dirname "$0")/../../.."
# shellcheck source=../deploy.sh
source infra/scripts/deploy.sh
state=$(mktemp -d /tmp/baton-migration-rollout.XXXXXXXX)
trap 'rm -f "$state/backend" "$state/frontend" "$state/docker"; rmdir "$state"' EXIT
export registry=local.invalid
old=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
next=bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
calls=
reject=false

# 모의 배포에는 가입 허용 설정을 전달하지 않는다.
read_signup_setting() { export BATON_SIGNUP_ENABLED=false; }
# 소셜 자격을 읽지 않는다.
read_social_settings() { return 0; }
# 발송 서비스를 사용하지 않는다.
read_notification_setting() { return 0; }
# 셸과 하위 프로세스 모두 실제 Docker에 연결할 수 없게 한다.
cat > "$state/docker" <<'DOCKER'
#!/bin/bash
[[ "$1 $2" == "image inspect" ]]
DOCKER
chmod 700 "$state/docker"
export PATH="$state:$PATH"
# 새 이미지를 받을 수 있는 상황을 재현한다.
fetch_image() { return 0; }

# 이전 앱이 자동 복귀할 때도 별도의 DB 대조 없이 기동하는지 추적한다.
activate() {
    calls+=" activate-$1-${2##*:}"
}

# 첫 배포에 실패하면 새 앱만 중지한다.
app() {
    calls+=" $1-$2"
}

# 검증 함수가 정상 이력 기록보다 먼저 실행돼야 한다.
verify_migrations() {
    calls+=" verify-$1"
    if [[ "$reject" == true ]]; then return 1; fi
    [[ "$1" == "$old" || "$(cat "$state/backend")" == "$old -" ]]
}

reject=true
if rollout backend "$next" 2>/dev/null; then exit 1; fi
[[ "$calls" == " activate-backend-$next verify-$next stop-backend" && ! -e "$state/backend" ]]

reject=false
rollout backend "$old"
calls=
reject=true
if rollout backend "$next" 2>/dev/null; then exit 1; fi
[[ "$calls" == " activate-backend-$next verify-$next activate-backend-$old" ]]
[[ "$(cat "$state/backend")" == "$old -" ]]

calls=
rollout frontend "$next"
[[ "$calls" == " activate-frontend-$next" && "$(cat "$state/backend")" == "$old -" ]]
reject=false
rollout backend "$next"
[[ "$(cat "$state/backend")" == "$next $old" ]]

# 같은 SHA로 설정만 바꿔 재배포해도 DB 검증을 다시 수행하고 직전 버전을 보존한다.
calls=
reject=true
if rollout backend "$next" 2>/dev/null; then exit 1; fi
[[ "$calls" == " activate-backend-$next verify-$next activate-backend-$next" ]]
[[ "$(cat "$state/backend")" == "$next $old" ]]
echo '첫 배포 중지, 복귀, 정상 기록 순서, 같은 SHA 재검증, 프런트 독립 배포 확인'
