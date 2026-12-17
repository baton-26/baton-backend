#!/bin/bash
# 새 서버의 첫 부팅에서만 디스크를 준비한다. Docker 시작 전 검사는 읽기만 수행한다.
set -euo pipefail

# Nitro에서는 연결 순서에 따라 NVMe 장치명이 바뀐다. 전체 디스크의 EBS 일련번호로 찾는다.
find_volume() {
    local volume_id=$1
    [[ "$volume_id" =~ ^vol-[0-9a-f]{17}$ ]] || return 1
    lsblk -dnro PATH,SERIAL,TYPE |
        awk -v serial="${volume_id//-/}" '$2 == serial && $3 == "disk" {print $1}'
}

# EC2 생성과 데이터 볼륨 연결 사이의 시간차를 기다린다.
wait_for_volume() {
    local disk attempt
    for ((attempt = 0; attempt < 180; attempt++)); do
        disk=$(find_volume "$1") || return 1
        if [[ -b "$disk" ]]; then
            printf '%s\n' "$disk"
            return
        fi
        sleep 2
    done
    echo "지정한 데이터 EBS를 찾지 못했습니다." >&2
    return 1
}

# 파티션, 마운트, 알 수 없는 서명 또는 기존 데이터가 있으면 포맷하지 않는다.
# 새 EBS는 한 번만 전체를 읽는다. 읽기 오류나 0이 아닌 바이트가 있어도 중단한다.
prepare_filesystem() {
    local disk=$1 bytes signatures mounts
    [[ "$(lsblk -nro TYPE "$disk")" == disk ]] || return 1
    mounts=$(lsblk -dnro MOUNTPOINTS "$disk") || return 1
    [[ -z "$mounts" ]] || return 1
    signatures=$(wipefs --noheadings --output TYPE "$disk") || return 1
    case "$signatures" in
        ext4) printf 'existing\n' ;;
        "")
            bytes=$(blockdev --getsize64 "$disk") || return 1
            [[ "$bytes" =~ ^[1-9][0-9]*$ ]] || return 1
            cmp -n "$bytes" "$disk" /dev/zero >&2 || return 1
            mkfs.ext4 -q "$disk" >&2 || return 1
            printf 'new\n'
            ;;
        *) echo "지원하지 않는 디스크 서명입니다." >&2; return 1 ;;
    esac
}

# 정확한 EBS의 루트가 /data에 마운트됐고 DB 경로도 같은 마운트에 있어야 한다.
verify_mount() {
    local disk=$1 path=$2 mount_id
    [[ -n "$disk" && "$(findmnt -nro SOURCE --mountpoint "$path")" == "$disk" ]] || return 1
    [[ "$(findmnt -nro FSTYPE --mountpoint "$path")" == ext4 ]] || return 1
    [[ -d "$path/postgres" && ! -L "$path/postgres" ]] || return 1
    mount_id=$(findmnt -nro ID --mountpoint "$path") || return 1
    [[ -n "$mount_id" && "$(findmnt -nro ID --target "$path/postgres")" == "$mount_id" ]]
}

# UUID로 재부팅 후에도 같은 파일 시스템을 연결한다. 기존 볼륨에 빈 DB 폴더를 보충하지 않는다.
initialize_volume() {
    local disk=$1 kind uuid
    kind=$(prepare_filesystem "$disk")
    uuid=$(blkid -s UUID -o value "$disk")
    [[ "$uuid" =~ ^[0-9a-f-]{36}$ ]] || return 1
    install -d -m 0755 /data
    cat > /etc/systemd/system/data.mount <<UNIT
[Unit]
Description=Baton PostgreSQL data volume

[Mount]
What=/dev/disk/by-uuid/$uuid
Where=/data
Type=ext4
Options=nodev,nosuid
UNIT
    systemctl daemon-reload
    systemctl start data.mount
    [[ "$(findmnt -nro SOURCE --mountpoint /data)" == "$disk" ]] || return 1
    if [[ "$kind" == new ]]; then
        install -d -m 0755 /data/postgres
    fi
    verify_mount "$disk" /data
}

# 소스 방식으로 불러오는 로컬 테스트는 실제 초기화 경로를 실행하지 않는다.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    case "$1" in
        init)
            device=$(wait_for_volume "$2")
            initialize_volume "$device"
            ;;
        check)
            device=$(find_volume "$2")
            verify_mount "$device" /data
            ;;
        *) exit 2 ;;
    esac
fi
