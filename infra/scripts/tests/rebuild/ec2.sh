#!/bin/bash
# 훈련 전용 이미지와 표식을 검사한 뒤 새 디스크에서만 작업한다.
set -euo pipefail
umask 077
export PATH=/usr/local/bin:/usr/sbin:/usr/bin:/bin:/snap/bin HOME=/root
cd /run/baton-rebuild-test
[[ -f /run/baton-rebuild && ! -e /opt/baton && $(hostname -I) == *"10.74.4.10 "* ]]
[[ $(cat /var/lib/cloud/data/instance-id) == "$1" ]]
timedatectl show -p NTPSynchronized --value | grep -qx yes

# 원래 디스크를 전달할 수 없도록 호출자와 이 서버에서 각각 검사한다.
prepare_disk() {
    local volume=$1 disk
    [[ $volume =~ ^vol-[a-f0-9]{17}$ && ! -e /data && ! -L /data ]]
    disk=$(lsblk -dnro PATH,SERIAL,TYPE |
        awk -v id="${volume//-/}" '$2==id && $3=="disk" {print $1}')
    [[ $disk =~ ^/dev/nvme[0-9]+n1$ && -b $disk ]]
    source infra/terraform/prod/prepare-new-disk.sh
    verify_unused "$disk" "/sys/class/block/${disk##*/}"
    create_filesystem "$disk"
    mkdir -m 0700 /data
    mount -o nodev,nosuid "$disk" /data
    [[ $(findmnt -nro SOURCE --mountpoint /data) == "$disk" ]]
    # 첫 이미지 다운로드 전이다. 격리한 물리 복원 컨테이너의 쓰기 계층도 새 EBS에 둔다.
    [[ -z $(docker ps -aq) && -z $(docker image ls -q) ]]
    systemctl stop docker.socket docker.service containerd.service
    mkdir -m 0700 /data/docker /data/containerd
    mount --bind /data/docker /var/lib/docker
    mount --bind /data/containerd /var/lib/containerd
    systemctl start containerd.service docker.service
    mountpoint -q /var/lib/docker
    mountpoint -q /var/lib/containerd
}

# release 커밋 외에 다른 태그를 받지 않는다. 임시 로그인 정보는 셸 종료 시 폐기한다.
pull_images() {
    export DOCKER_CONFIG
    DOCKER_CONFIG=$(mktemp -d)
    trap 'rm -f "$DOCKER_CONFIG/config.json"; rmdir "$DOCKER_CONFIG"' EXIT
    aws ecr get-login-password --region ap-northeast-2 |
        docker login --username AWS --password-stdin "$registry" >/dev/null
    docker pull -q "$backend" >/dev/null
    docker pull -q "$frontend" >/dev/null
    docker logout "$registry" >/dev/null
    docker pull -q "$(cd infra/scripts/backup && python3 -B -c 'from postgres import IMAGE;print(IMAGE)')" >/dev/null
}

# 웹 검사가 끝나도 복구용 컨테이너나 볼륨이 남으면 실패로 처리한다.
exercise() {
    local account=$1 cutoff=$2
    export BATON_REBUILD_DIR
    BATON_REBUILD_DIR=$(mktemp -d /data/catalog.XXXXXXXX)
    python3 -B infra/scripts/tests/rebuild/snapshot.py "$account" "$cutoff" "$BATON_REBUILD_DIR"
    bash infra/scripts/tests/check-https.sh "$backend" "$frontend" --rebuild > /run/rebuild-web.log 2>&1
    grep -x REBUILD_EMPTY_PRIVATE_TABLES_OK /run/rebuild-web.log
    grep -x REBUILD_WEB_OK /run/rebuild-web.log
    [[ -z $(docker ps -aq) && -z $(docker volume ls -q) ]]
    echo REBUILD_CLEAN_OK
}

[[ $3 =~ ^[0-9]{12}$ && $4 =~ ^[0-9]{10}$ && $5 =~ ^[a-f0-9]{40}$ && $6 =~ ^[a-f0-9]{40}$ ]]
registry=$3.dkr.ecr.ap-northeast-2.amazonaws.com
backend=$registry/baton-backend:$5
frontend=$registry/baton-frontend:$6
prepare_disk "$2"
echo REBUILD_DISK_OK
pull_images
echo REBUILD_IMAGES_OK
exercise "$3" "$4"
