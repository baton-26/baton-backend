#!/bin/bash
# 임시 설정 파일과 Compose 렌더링만 사용한다. 컨테이너 시작, AWS 조회, SMTP 연결은 하지 않는다.
set -euo pipefail
bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
source "$bundle/scripts/runtime.sh"
root=$(mktemp -d /tmp/baton-notification.XXXXXXXX)
home="$root/home"
mkdir -p "$home/state"
trap '[[ "$root" =~ ^/tmp/baton-notification\.[a-zA-Z0-9]{8}$ ]] && rm -rf -- "$root"' EXIT

# macOS 기본 셸에 flock 실행 파일이 없으면 테스트 프로세스의 같은 9번 파일을 잠근다.
if ! command -v flock >/dev/null; then
    flock() {
        python3 -c 'import fcntl; fcntl.flock(9, fcntl.LOCK_EX | fcntl.LOCK_NB)'
    }
fi

# 거부되어야 하는 설정을 실수로 허용하면 즉시 실패한다.
reject() {
    if "$@" >/dev/null 2>&1; then
        echo "거부해야 하는 동작입니다. $1" >&2
        exit 1
    fi
}

# 최신 파일에서 검토한 설정을 단계별로 빼서 각 버전의 실제 파일 해시와 대조한다.
for version in kakao google notification previous original changed; do
    mkdir "$root/$version"
    cp -R "$bundle/docker" "$bundle/nginx" "$root/$version/"
done
app_file=docker/compose.app.yml
sed '/^      BATON_NAVER_/d' "$bundle/$app_file" > "$root/kakao/$app_file"
sed '/^      BATON_KAKAO_/d' "$root/kakao/$app_file" > "$root/google/$app_file"
sed '/^      BATON_GOOGLE_/d' "$root/google/$app_file" > "$root/notification/$app_file"
sed '/^      BATON_NOTIFICATION_EMAIL_/d' "$root/notification/$app_file" > "$root/previous/$app_file"
sed -e '/^      BATON_SIGNUP_ENABLED:/d' -e '/^  frontend:$/,/^  backend:$/ { /^    environment:$/d; }' \
    "$root/previous/$app_file" > "$root/original/$app_file"
check_bundle_update "$root/original" "$root/previous"
check_bundle_update "$root/previous" "$root/notification"
check_bundle_update "$root/notification" "$root/google"
check_bundle_update "$root/google" "$root/kakao"
check_bundle_update "$root/kakao" "$bundle"
reject check_bundle_update "$root/google" "$bundle"
reject check_bundle_update "$bundle" "$root/kakao"
reject check_bundle_update "$root/kakao" "$root/google"
check_bundle_update "$bundle" "$root/changed"
reject check_bundle_update "$bundle" "$root/google"
reject check_bundle_update "$root/notification" "$bundle"
reject check_bundle_update "$root/google" "$root/notification"
reject check_bundle_update "$bundle" "$root/notification"
reject check_bundle_update "$root/notification" "$root/previous"
reject check_bundle_update "$root/original" "$root/notification"
reject check_bundle_update "$root/previous" "$bundle"
echo '# unapproved' >> "$root/changed/$app_file"
reject check_bundle_update "$root/kakao" "$root/changed"
echo "승인된 다섯 단계의 Compose 변경만 허용"

export BATON_BACKEND_IMAGE=api:local BATON_FRONTEND_IMAGE=web:local
export BATON_DB_PASSWORD=unused BATON_JWT_PRIVATE_KEY=unused BATON_REDIS_PASSWORD=unused
export BATON_SES_USERNAME=unused BATON_SES_PASSWORD=unused BATON_SES_ENABLED=true BATON_SIGNUP_ENABLED=false
export BATON_NOTIFICATION_EMAIL_ENABLED=true BATON_NOTIFICATION_EMAIL_SINCE=stale
app_project=baton-mail-config-test

# 설정 전체가 터미널로 나오지 않게 하고 백엔드에만 알림 스위치가 있는지 확인한다.
check_render() {
    read_notification_setting
    app config --format json | jq -e --arg enabled "$1" --arg since "$2" '
        (.services.backend.environment | .BATON_SES_ENABLED == "true" and .BATON_SIGNUP_ENABLED == "false"
            and .BATON_NOTIFICATION_EMAIL_ENABLED == $enabled and .BATON_NOTIFICATION_EMAIL_SINCE == $since)
        and (.services.frontend.environment | .BATON_SIGNUP_ENABLED == "false"
            and (has("BATON_NOTIFICATION_EMAIL_ENABLED") or has("BATON_NOTIFICATION_EMAIL_SINCE") | not))
    ' >/dev/null
}

flag="$home/enable-notification-email"
saved="$home/state/notification-email-since"
check_render false ""
reject configure_notification_email start
touch "$home/enable-ses"
reject configure_notification_email resume
configure_notification_email start
initial=$(cat "$saved")
check_render true "$initial"
reject configure_notification_email start
configure_notification_email stop
check_render false ""
reject configure_notification_email start
configure_notification_email resume
check_render true "$initial"
echo "기본 중지, 최초 시각 고정, 일시 중지와 재개, 가입 설정과 분리 확인"

mv "$home/state" "$home/original-state"
ln -s "$home/original-state" "$home/state"
reject read_notification_setting
unlink "$home/state"
mv "$home/original-state" "$home/state"
BATON_SES_ENABLED=false
reject read_notification_setting
BATON_SES_ENABLED=true
printf '2026-01-01T00:00:00.000000Z\n' > "$flag"
reject read_notification_setting
for bad in '' 'invalid' '2026-02-30T00:00:00.000000Z' '2999-01-01T00:00:00.000000Z' "$initial"$'\nextra'; do
    printf '%s\n' "$bad" > "$saved"
    cp "$saved" "$flag"
    reject read_notification_setting
done
printf '%s\n' "$initial" > "$saved"
rm "$flag"
ln -s "$saved" "$flag"
reject read_notification_setting
rm "$flag"
cp "$saved" "$flag"
rm "$saved"
reject read_notification_setting
ln -s "$flag" "$saved"
reject read_notification_setting
echo "SES 미사용, 시각 변경·누락·형식 오류·미래 시각, 심볼릭 링크 거부 확인"
