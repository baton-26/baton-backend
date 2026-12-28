#!/bin/bash
# AWS 대신 가상 응답으로 구글·카카오·네이버 설정 분리와 배포 중단 조건을 확인한다.
set -euo pipefail
bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
source "$bundle/scripts/runtime.sh"
source "$bundle/scripts/deploy.sh"
home=$(mktemp -d /tmp/baton-google.XXXXXXXX)
trap '[[ "$home" =~ ^/tmp/baton-google\.[a-zA-Z0-9]{8}$ ]] && rm -rf -- "$home"' EXIT
google_flag="$home/enable-google-login"
kakao_flag="$home/enable-kakao-login"
naver_flag="$home/enable-naver-login"
state="$home/state"
registry=example.invalid
app_project=baton-google-config-test
export BATON_DB_PASSWORD=unused BATON_REDIS_PASSWORD=unused BATON_JWT_PRIVATE_KEY=unused
export BATON_FRONTEND_IMAGE=web:local BATON_BACKEND_IMAGE=api:local
export BATON_GOOGLE_ENABLED=true BATON_GOOGLE_CLIENT_ID=stale BATON_GOOGLE_CLIENT_SECRET=stale
export BATON_KAKAO_ENABLED=true BATON_KAKAO_CLIENT_ID=stale BATON_KAKAO_CLIENT_SECRET=stale
export BATON_NAVER_ENABLED=true BATON_NAVER_CLIENT_ID=stale BATON_NAVER_CLIENT_SECRET=stale

# 허용된 제공자별 두 요청에만 응답한다. 조회 기록에는 파라미터 이름만 남긴다.
aws() {
    [[ "$1 $2 $3 $5 $6 $7" == "ssm get-parameter --name --with-decryption --output json" ]] || return 1
    local name=$4 type=SecureString value
    echo "$name" >> "$home/requests"
    case "$name" in
        /baton/prod/BATON_GOOGLE_CLIENT_ID) value=local-google ;;
        /baton/prod/BATON_GOOGLE_CLIENT_SECRET) value=google-test-only ;;
        /baton/prod/BATON_KAKAO_CLIENT_ID) value=local-kakao ;;
        /baton/prod/BATON_NAVER_CLIENT_ID) value=local-naver ;;
        /baton/prod/BATON_KAKAO_CLIENT_SECRET) value=kakao-test-only ;;
        /baton/prod/BATON_NAVER_CLIENT_SECRET) value=naver-test-only ;;
        *) return 1 ;;
    esac
    if [[ "$name" == "${failed_name:-}" ]]; then
        case "$failure" in
            missing) return 1 ;;
            plaintext) type=String ;;
            wrong-name) name=/baton/prod/other ;;
            empty) value="" ;;
            multiline) value=$'invalid\nvalue' ;;
        esac
    fi
    jq -n --arg name "$name" --arg type "$type" --arg value "$value" \
        '{Parameter: {Name: $name, Type: $type, Value: $value}}'
}

# 화면과 프록시에는 설정이 하나도 전달되지 않아야 한다. 렌더링 결과는 출력하지 않는다.
check_render() {
    app config --format json | jq -e --arg google "$1" --arg kakao "$2" --arg naver "$3" '
        (.services.backend.environment |
            .BATON_SIGNUP_ENABLED == "false" and
            .BATON_GOOGLE_ENABLED == $google and .BATON_KAKAO_ENABLED == $kakao and .BATON_NAVER_ENABLED == $naver and
            (if $google == "true" then
                .BATON_GOOGLE_CLIENT_ID == "local-google" and .BATON_GOOGLE_CLIENT_SECRET == "google-test-only"
             else .BATON_GOOGLE_CLIENT_ID == "" and .BATON_GOOGLE_CLIENT_SECRET == "" end) and
            (if $kakao == "true" then
                .BATON_KAKAO_CLIENT_ID == "local-kakao" and .BATON_KAKAO_CLIENT_SECRET == "kakao-test-only"
             else .BATON_KAKAO_CLIENT_ID == "" and .BATON_KAKAO_CLIENT_SECRET == "" end) and
            (if $naver == "true" then
                .BATON_NAVER_CLIENT_ID == "local-naver" and .BATON_NAVER_CLIENT_SECRET == "naver-test-only"
             else .BATON_NAVER_CLIENT_ID == "" and .BATON_NAVER_CLIENT_SECRET == "" end))
        and all(.services.frontend, .services.nginx;
            (.environment // {} | keys | all(test("^BATON_(GOOGLE|KAKAO|NAVER)_") | not)))
    ' >/dev/null
}

# 배포 차단 시험은 이미지를 내려받거나 실제 컨테이너를 교체할 수 없다.
fetch_image() {
    touch "$home/attempted"
    return 1
}

# 세 표시 파일의 여덟 조합에서 실제로 조회한 이름과 전달한 값을 함께 대조한다.
check_providers() {
    : > "$home/requests"
    : > "$home/expected"
    if [[ "$1" == true ]]; then
        printf '/baton/prod/BATON_GOOGLE_CLIENT_%s\n' ID SECRET >> "$home/expected"
    fi
    if [[ "$2" == true ]]; then
        printf '/baton/prod/BATON_KAKAO_CLIENT_%s\n' ID SECRET >> "$home/expected"
    fi
    if [[ "$3" == true ]]; then
        printf '/baton/prod/BATON_NAVER_CLIENT_%s\n' ID SECRET >> "$home/expected"
    fi
    read_social_settings google
    read_social_settings kakao
    read_social_settings naver
    cmp "$home/requests" "$home/expected"
    check_render "$@"
}

read_signup_setting
check_providers false false false
for provider in google kakao naver; do
    flag="$home/enable-$provider-login"
    ln -s "$home/absent" "$flag"
    if read_social_settings "$provider"; then exit 1; fi
    unlink "$flag"
done
touch "$google_flag" "$kakao_flag" "$naver_flag"
if rollout frontend example >/dev/null 2>&1; then exit 1; fi
[[ ! -s "$home/requests" && -e "$home/attempted" ]]
unlink "$home/attempted"
for google in false true; do
    for kakao in false true; do
        for naver in false true; do
            for provider in google kakao naver; do
                flag="$home/enable-$provider-login"
                if [[ "${!provider}" == true ]]; then touch "$flag"; else rm -f "$flag"; fi
            done
            check_providers "$google" "$kakao" "$naver"
        done
    done
done
echo "기본 비활성, 프런트 배포 시 미조회, 제공자별 백엔드 전용 설정 전달 확인"

# 한쪽만 잘못되어도 다른 제공자의 비밀값을 노출하거나 이미지를 교체하면 안 된다.
for name in GOOGLE KAKAO NAVER; do
    for field in ID SECRET; do
        failed_name="/baton/prod/BATON_${name}_CLIENT_${field}"
        for failure in missing plaintext wrong-name empty multiline; do
            if rollout backend example >"$home/output" 2>&1; then exit 1; fi
            if grep -Eq 'local-google|local-kakao|local-naver|test-only' "$home/output"; then exit 1; fi
            [[ ! -e "$home/attempted" ]]
            if [[ "$name" == GOOGLE ]]; then
                grep -q '구글 로그인 설정' "$home/output"
                [[ "$BATON_GOOGLE_ENABLED" == false && -z "$BATON_GOOGLE_CLIENT_ID" && -z "$BATON_GOOGLE_CLIENT_SECRET" ]]
            elif [[ "$name" == KAKAO ]]; then
                grep -q '카카오 로그인 설정' "$home/output"
                [[ "$BATON_KAKAO_ENABLED" == false && -z "$BATON_KAKAO_CLIENT_ID" && -z "$BATON_KAKAO_CLIENT_SECRET" ]]
            else
                grep -q '네이버 로그인 설정' "$home/output"
                [[ "$BATON_NAVER_ENABLED" == false && -z "$BATON_NAVER_CLIENT_ID" && -z "$BATON_NAVER_CLIENT_SECRET" ]]
            fi
        done
    done
done
echo "누락·평문·대상 불일치·빈 값·여러 줄은 이미지 교체 전에 차단"
