#!/bin/bash
# recover-volume.sh가 SSM으로 전달한다. Terraform 사용자 데이터나 Docker 시작 경로에 넣지 않는다.
set -euo pipefail

# 이번 연결에서 쓰기, 폐기 또는 진행 중인 I/O가 하나라도 있으면 중단한다.
verify_unused() {
    local disk=$1 sys=$2 mounts signatures holders
    [[ "$(blockdev --getsize64 "$disk")" == 32212254720 ]] || return 1
    [[ "$(lsblk -nro TYPE "$disk")" == disk ]] || return 1
    mounts=$(lsblk -dnro MOUNTPOINTS "$disk") || return 1
    signatures=$(wipefs -n --noheadings --output TYPE "$disk") || return 1
    holders=$(ls -A "$sys/holders") || return 1
    [[ -z "$mounts$signatures$holders" ]] || return 1
    awk 'NF >= 15 && $5 == 0 && $7 == 0 && $9 == 0 && $12 == 0 && $14 == 0 { ok=1 }
         END { exit !ok }' "$sys/stat"
}

# 새 ext4 안에 빈 postgres 디렉터리를 함께 만든다. 기존 ext4에는 경로를 보충하지 않는다.
create_filesystem() {
    local disk=$1 seed
    seed=$(mktemp -d) || return 1
    install -d -m 0755 "$seed/postgres" || return 1
    mkfs.ext4 -q -E nodiscard -d "$seed" "$disk" </dev/null || return 1
    rmdir "$seed/postgres" "$seed"
    [[ "$(blkid -p -s TYPE -o value "$disk")" == ext4 ]]
}

# 첫 부팅의 0 검사에서 멈춘 경우만 허용한다. 대상 장치명은 운영자에게 입력받지 않는다.
main() {
    local mode=$1 instance=$2 volume=$3 expected_boot=$4 digest=$5 disk boot
    local script=/var/lib/cloud/instance/scripts/part-001
    exec 9>/run/baton-init.lock
    flock -n 9
    [[ "$(cat /var/lib/cloud/data/instance-id)" == "$instance" ]]
    [[ "$(sha256sum "$script" | cut -d" " -f1)" == "$digest" ]]
    [[ ! -e /etc/systemd/system/data.mount && ! -L /data ]]
    if [[ -e /data ]]; then
        if mountpoint -q /data; then return 1; fi
        local contents
        contents=$(ls -A /data)
        [[ -d /data && -z "$contents" ]]
    fi
    [[ "$(systemctl is-active docker.service || true)" == inactive ]]
    systemctl is-failed --quiet cloud-final.service
    boot=$(cat /proc/sys/kernel/random/boot_id)
    disk=$(lsblk -dnro PATH,SERIAL,TYPE |
        awk -v serial="${volume//-/}" '$2 == serial && $3 == "disk" {print $1}')
    [[ "$disk" =~ ^/dev/nvme[0-9]+n1$ && -b "$disk" ]]
    # 재부팅 전이나 다른 디스크의 오류는 근거로 삼지 않는다.
    journalctl -b 0 -u cloud-final.service --no-pager |
        grep -F "$disk /dev/zero differ: byte " >/dev/null
    verify_unused "$disk" "/sys/class/block/${disk##*/}" || {
        echo "기존 데이터 또는 사용 흔적이 있거나 디스크 검사가 실패했습니다." >&2
        exit 1
    }
    if [[ "$mode" == check ]]; then
        printf '신규 디스크 검사 통과  %s  %s  %s\n' "$instance" "$volume" "$boot"
        return
    fi
    [[ "$mode" == initialize && "$boot" == "$expected_boot" ]]
    [[ "$(lsblk -dnro SERIAL "$disk")" == "${volume//-/}" ]]
    create_filesystem "$disk"
    echo 'ext4 생성 완료. 이후 실패 시 포맷하지 말고 설치 로그를 확인하세요.'
    udevadm settle
    # 검토한 스크립트의 기존 ext4 처리, systemd 연결, Docker 설치 경로를 그대로 사용한다.
    local log=/var/log/baton-stage4-init.log
    install -m 0600 /dev/null "$log"
    /bin/bash "$script" >"$log" 2>&1
    /usr/local/sbin/baton-data check "$volume"
    systemctl is-active --quiet docker.service
    docker compose version
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    main "$@"
fi
