#!/bin/bash
# 전용 Docker 컨테이너의 /tmp에서만 실행한다. 블록 장치에는 접근하지 않는다.
set -euo pipefail
export PATH="$PATH:/usr/sbin"
[[ "$(findmnt -nro FSTYPE --mountpoint /tmp)" == tmpfs ]] || exit 1
# shellcheck source=../mount-data.sh
source /check/mount-data.sh

sandbox=$(mktemp -d /tmp/volume-test.XXXXXXXX)
image="$sandbox/volume.img"
truncate -s 16M "$image"

# 디스크 식별과 크기만 대역으로 처리한다. 서명 검사와 ext4 생성은 실제 파일에서 수행한다.
lsblk() {
    case "$2" in
        PATH,SERIAL,TYPE)
            printf '%s\n' '/dev/nvme0n1 volaaaaaaaaaaaaaaaaa disk' \
                '/dev/nvme1n1 vol0123456789abcdef0 disk' ;;
        TYPE) printf '%s\n' "$device_type" ;;
        MOUNTPOINTS) printf '%s\n' "$test_mounts" ;;
        *) return 1 ;;
    esac
}

# 테스트 파일 이외에는 크기를 반환하지 않아 초기화를 차단한다.
blockdev() {
    [[ "$1" == --getsize64 && "$2" == "$image" && -f "$2" ]] || return 1
    stat -c %s "$image"
}

# 음수 사례가 잘못 통과하면 어떤 조건이 빠졌는지 표시한다.
expect_rejection() {
    if "$@" >/dev/null 2>&1; then
        printf '거부해야 하는 요청이 성공했습니다. %s\n' "$*" >&2
        exit 1
    fi
}

[[ "$(find_volume vol-0123456789abcdef0)" == /dev/nvme1n1 ]]
[[ -z "$(find_volume vol-bbbbbbbbbbbbbbbbb)" ]]
expect_rejection find_volume invalid

device_type=part
test_mounts=""
expect_rejection prepare_filesystem "$image"
device_type=disk
test_mounts=/already-mounted
expect_rejection prepare_filesystem "$image"
test_mounts=""

# 서명이 없어도 마지막 바이트에 데이터가 있으면 덮어쓰지 않는다.
printf X | dd of="$image" bs=1 seek=16777215 conv=notrunc status=none
expect_rejection prepare_filesystem "$image"
[[ "$(tail -c 1 "$image")" == X ]]
truncate -s 0 "$image"
truncate -s 16M "$image"
[[ "$(prepare_filesystem "$image")" == new ]]
uuid=$(blkid -s UUID -o value "$image")
[[ -n "$uuid" && "$(prepare_filesystem "$image")" == existing ]]
[[ "$(blkid -s UUID -o value "$image")" == "$uuid" ]]

# 마운트 인식 결과만 대역으로 바꾼다. 시스템의 마운트 상태는 변경하지 않는다.
findmnt() {
    case "$2" in
        SOURCE) printf '%s\n' "$source_disk" ;;
        FSTYPE) printf '%s\n' ext4 ;;
        ID)
            if [[ "$3" == --mountpoint ]]; then echo 10; else echo "$child_mount"; fi ;;
        *) return 1 ;;
    esac
}

source_disk=/dev/nvme1n1
child_mount=10
expect_rejection verify_mount /dev/nvme1n1 "$sandbox"
mkdir "$sandbox/postgres"
verify_mount /dev/nvme1n1 "$sandbox"
expect_rejection verify_mount /dev/nvme0n1 "$sandbox"
source_disk=""
expect_rejection verify_mount /dev/nvme1n1 "$sandbox"
source_disk=/dev/nvme1n1
child_mount=11
expect_rejection verify_mount /dev/nvme1n1 "$sandbox"
echo "디스크 식별, 데이터 보존, 마운트 차단 검증 통과"
