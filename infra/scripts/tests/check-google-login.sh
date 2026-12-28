#!/bin/bash
# AWS 대신 가상 응답으로 백엔드 전용 설정과 배포 중단 조건을 확인한다.
set -euo pipefail
bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
source "$bundle/scripts/runtime.sh"
source "$bundle/scripts/deploy.sh"
home=$(mktemp -d /tmp/baton-google.XXXXXXXX)
trap '[[ "$home" =~ ^/tmp/baton-google\.[a-zA-Z0-9]{8}$ ]] && rm -rf -- "$home"' EXIT
flag="$home/enable-google-login"
state="$home/state"
registry=example.invalid
app_project=baton-google-config-test
export BATON_DB_PASSWORD=unused BATON_REDIS_PASSWORD=unused BATON_JWT_PRIVATE_KEY=unused
export BATON_FRONTEND_IMAGE=web:local BATON_BACKEND_IMAGE=api:local
export BATON_GOOGLE_ENABLED=true BATON_GOOGLE_CLIENT_ID=stale BATON_GOOGLE_CLIENT_SECRET=stale

# 허용된 두 요청에만 응답한다. 조회 기록에는 파라미터 이름만 남긴다.
aws() {
    [[ "$1 $2 $3 $5 $6 $7" == "ssm get-parameter --name --with-decryption --output json" ]] || return 1
    local name=$4 type=SecureString value
    echo "$name" >> "$home/requests"
    case "$name" in
        /baton/prod/BATON_GOOGLE_CLIENT_ID) value=local-id ;;
        /baton/prod/BATON_GOOGLE_CLIENT_SECRET)
            value=test-only
            case "${failure:-}" in
                missing) return 1 ;;
                plaintext) type=String ;;
                wrong-name) name=/baton/prod/other ;;
                empty) value="" ;;
                multiline) value=$'invalid\nvalue' ;;
            esac ;;
        *) return 1 ;;
    esac
    jq -n --arg name "$name" --arg type "$type" --arg value "$value" \
        '{Parameter: {Name: $name, Type: $type, Value: $value}}'
}

# 화면과 프록시에는 설정이 하나도 전달되지 않아야 한다. 렌더링 결과는 출력하지 않는다.
check_render() {
    app config --format json | jq -e --arg enabled "$1" '
        (.services.backend.environment |
            .BATON_GOOGLE_ENABLED == $enabled and .BATON_SIGNUP_ENABLED == "false" and
            (if $enabled == "true" then
                .BATON_GOOGLE_CLIENT_ID == "local-id" and .BATON_GOOGLE_CLIENT_SECRET == "test-only"
             else .BATON_GOOGLE_CLIENT_ID == "" and .BATON_GOOGLE_CLIENT_SECRET == "" end))
        and all(.services.frontend, .services.nginx;
            (.environment // {} | keys | all(startswith("BATON_GOOGLE_") | not)))
    ' >/dev/null
}

# 배포 차단 시험은 이미지를 내려받거나 실제 컨테이너를 교체할 수 없다.
fetch_image() {
    touch "$home/attempted"
    return 1
}

read_signup_setting
read_google_settings
[[ ! -e "$home/requests" ]]
check_render false
ln -s "$home/absent" "$flag"
if read_google_settings; then exit 1; fi
unlink "$flag"
touch "$flag"
if rollout frontend example >/dev/null 2>&1; then exit 1; fi
[[ ! -e "$home/requests" && -e "$home/attempted" ]]
unlink "$home/attempted"
read_google_settings
[[ $(wc -l < "$home/requests") -eq 2 ]]
check_render true
echo "기본 비활성, 프런트 배포 시 미조회, 활성화 시 백엔드에만 두 항목 전달 확인"

for failure in missing plaintext wrong-name empty multiline; do
    if rollout backend example >"$home/output" 2>&1; then exit 1; fi
    grep -q '구글 로그인 설정' "$home/output"
    if grep -Eq 'local-id|test-only' "$home/output"; then exit 1; fi
    [[ ! -e "$home/attempted" && "$BATON_GOOGLE_ENABLED" == false ]]
    [[ -z "$BATON_GOOGLE_CLIENT_ID" && -z "$BATON_GOOGLE_CLIENT_SECRET" ]]
done
echo "누락·평문·대상 불일치·빈 값·여러 줄은 이미지 교체 전에 차단"
