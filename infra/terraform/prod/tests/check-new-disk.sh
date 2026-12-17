#!/bin/bash
# 디스크 대신 권한을 제거한 컨테이너의 메모리 파일만 사용한다.
set -euo pipefail
export PATH="$PATH:/usr/sbin"
[[ "$(findmnt -nro FSTYPE --mountpoint /tmp)" == tmpfs ]]
# shellcheck source=../prepare-new-disk.sh
source /check/prepare-new-disk.sh
sys=$(mktemp -d)
mkdir "$sys/holders"
image="$sys/test.img"
dd if=/dev/urandom of="$image" bs=1M count=20 status=none
original=$(sha256sum "$image")
device_type=disk
mounts_seen=""

# 크기와 장치 정보만 대역을 쓴다. 서명과 ext4 내용은 실제 유틸리티로 검사한다.
blockdev() {
    [[ "$1" == --getsize64 && "$2" == "$image" && -f "$2" ]] || return 1
    echo 32212254720
}

# 마운트 조회 실패와 미사용 장치의 빈 결과를 구분한다.
lsblk() {
    case "$2" in
        TYPE) printf '%s\n' "$device_type" ;;
        MOUNTPOINTS) printf '%s\n' "$mounts_seen" ;;
        *) return 1 ;;
    esac
}

# 거부할 때는 원본 바이트가 보존돼야 한다.
reject() {
    if verify_unused "$image" "$sys"; then
        echo "차단되지 않은 조건 $1" >&2
        exit 1
    fi
    [[ "$(sha256sum "$image")" == "$original" ]]
}

clean="1 0 1 0 0 0 0 0 0 0 0 0 0 0 0 0 0"
for field in 5 7 9 12 14; do
    awk -v field="$field" '{$field=1; print}' <<<"$clean" >"$sys/stat"
    reject "stat $field"
done
echo "$clean" >"$sys/stat"
device_type=part reject partition
mounts_seen=/data reject mounted
touch "$sys/holders/dm-0"
reject holder
unlink "$sys/holders/dm-0"
verify_unused "$image" "$sys"
create_filesystem "$image"
debugfs -R 'stat /postgres' "$image" 2>/dev/null | grep -F 'Type: directory' >/dev/null
fsck.ext4 -fn "$image" >/dev/null
original=$(sha256sum "$image")
reject ext4
echo "디스크 사용 흔적 차단, 난수 파일 초기화, postgres 경로 및 재초기화 차단 검증 통과"
