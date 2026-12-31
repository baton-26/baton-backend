#!/bin/bash
# 운영자 SSM과 systemd 전용. ACME 계정 키는 호스트에서만 관리한다.
set -euo pipefail
umask 077
home=/opt/baton
bundle=$(cd "$(dirname "$0")/../.." && pwd -P)
root=/data/baton-tls
source "$bundle/scripts/runtime.sh"

# Nginx가 제공하는 인증서를 검증하고 갱신 대상으로 준비한 인증서와 대조한다.
serving() {
    local cert=$1
    openssl s_client -connect "127.0.0.1:${BATON_TLS_PORT:-18443}" -servername baton26.kr \
        -verify_hostname baton26.kr -verify_return_error </dev/null 2>/dev/null |
        openssl x509 -outform DER 2>/dev/null |
        cmp -s - <(openssl x509 -in "$cert" -outform DER)
}

# 다시 읽기 요청 후 신호 전송 결과와 실제 제공하는 인증서를 모두 확인한다.
reload_and_verify() {
    local attempt
    app exec -T nginx nginx -t || return 1
    app exec -T nginx nginx -s reload || return 1
    for attempt in {1..10}; do
        if serving "$root/nginx/site.pem"; then return 0; fi
        sleep 1
    done
    return 1
}

# 같은 EBS 안에서 파일 하나를 교체한다. 이전 파일은 컨테이너 밖에 남겨 실패 시 즉시 복구한다.
activate_pair() {
    local next=$1 current="$root/nginx/site.pem" old="$root/previous.pem"
    if [[ -s $current ]]; then
        if cmp -s "$current" "$next"; then
            rm -f "$next" || return 1
            if [[ -f "$home/enable-https" ]] && ! serving "$current"; then
                reload_and_verify || return 1
            fi
            return 0
        fi
        cp -p "$current" "$old" || return 1
    elif [[ -e "$home/enable-https" ]]; then
        echo '기존 인증서를 먼저 확인하세요.' >&2
        return 1
    fi
    mv -f "$next" "$current" || return 1
    if [[ -f "$home/enable-https" ]] && ! reload_and_verify; then
        if ! mv -f "$old" "$current" || ! reload_and_verify; then
            echo '기존 인증서 재적용 실패' >&2
        fi
        return 1
    fi
}

# 두 도메인과 공개 키를 대조한다. Nginx에는 체인과 그 개인 키를 담은 PEM 하나만 읽기 전용으로 제공한다.
publish() {
    local live="$root/acme/live/baton26.kr" next host public_key private_pub
    for host in baton26.kr www.baton26.kr; do
        openssl verify -verify_hostname "$host" -untrusted "$live/chain.pem" "$live/cert.pem" >/dev/null
    done
    openssl x509 -in "$live/cert.pem" -checkend 86400 -noout
    public_key=$(openssl x509 -in "$live/cert.pem" -pubkey -noout)
    private_pub=$(openssl pkey -in "$live/privkey.pem" -pubout)
    [[ -n $public_key && $public_key == "$private_pub" ]]
    install -d -o root -g 101 -m 0750 "$root/nginx"
    next=$(mktemp "$root/site.XXXXXXXX")
    cat "$live/fullchain.pem" "$live/privkey.pem" > "$next"
    chgrp 101 "$next"
    chmod 0640 "$next"
    activate_pair "$next"
}

# Ubuntu의 기본 타이머는 /etc/letsencrypt만 읽는다. 데이터 EBS 전용으로 별도 예약한다.
schedule() {
    cat > /etc/systemd/system/baton-certificate.service <<'UNIT'
[Unit]
Description=Renew and verify Baton TLS
After=network-online.target docker.service
RequiresMountsFor=/data
[Service]
Type=oneshot
ExecStart=/bin/bash /opt/baton/current/scripts/https/certificate.sh renew
TimeoutStartSec=30min
UNIT
    cat > /etc/systemd/system/baton-certificate.timer <<'UNIT'
[Unit]
Description=Check Baton TLS renewal twice daily
[Timer]
OnCalendar=*-*-* 00,12:00:00
RandomizedDelaySec=2h
Persistent=true
[Install]
WantedBy=timers.target
UNIT
    systemctl daemon-reload
    systemctl enable --now baton-certificate.timer
    systemctl is-active baton-certificate.timer
}

# 발급과 갱신에는 서버 역할의 DNS-01 권한만 사용한다. 갱신 시점은 Certbot에 맡긴다.
main() {
    [[ $# == 1 ]] || exit 2
    lock_deployment 360
    [[ $bundle == "$(readlink -f "$home/current")" ]]
    server_context
    if [[ -e $home/state/bluegreen.json || -L $home/state/bluegreen.json ]]; then
        route_state certificate
    else
        require_legacy_routes
    fi
    install -d -m 0700 "$root" "$root/acme" "$root/work" "$root/log"
    local options=(--config-dir "$root/acme" --work-dir "$root/work" --logs-dir "$root/log"
        --cert-name baton26.kr --non-interactive)
    case "$1" in
        issue|stage)
            local test=()
            [[ $1 != stage ]] || test+=(--dry-run)
            certbot certonly "${options[@]}" "${test[@]}" --dns-route53 --agree-tos \
                --email "${BATON_ACME_EMAIL:?}" -d baton26.kr -d www.baton26.kr
            if [[ $1 == issue ]]; then publish; fi ;;
        renew) certbot renew "${options[@]}" --no-random-sleep-on-renew; publish ;;
        test) certbot renew "${options[@]}" --dry-run --no-random-sleep-on-renew ;;
        schedule) [[ -s $root/nginx/site.pem ]]; schedule ;;
        *) exit 2 ;;
    esac
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then main "$@"; fi
