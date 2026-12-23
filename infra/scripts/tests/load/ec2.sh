#!/bin/bash
# 승인한 임시 EC2 두 대에서만 실행한다. 제어 명령은 운영용 파일을 읽지 않는다.
set -euo pipefail
umask 077
export PATH="/usr/local/bin:/usr/sbin:/usr/bin:/bin:/snap/bin" HOME=/root
cd /run/baton-load
load=infra/scripts/tests/load

# 생성 계획과 EC2 API 양쪽에서 확인한 이번 시험 전용 30GiB 디스크만 초기화한다.
mount_test_disk() {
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
}

# ECR 인증은 일회용 디렉터리에서만 사용한다. 두 태그는 사전에 정한 release SHA다.
start_target() {
    local registry=$1 backend=$2 frontend=$3 volume=$4
    [[ -f /run/baton-load-target && $(hostname -I) == *"10.74.3.10 "* ]]
    [[ $registry =~ ^[0-9]{12}\.dkr\.ecr\.ap-northeast-2\.amazonaws\.com$ ]]
    [[ $backend =~ ^[a-f0-9]{40}$ && $frontend =~ ^[a-f0-9]{40}$ ]]
    mount_test_disk "$volume"
    export DOCKER_CONFIG=/run/baton-load-auth
    mkdir -m 0700 "$DOCKER_CONFIG"
    trap 'rm -f "$DOCKER_CONFIG/config.json"' EXIT
    /snap/bin/aws ecr get-login-password --region ap-northeast-2 |
        docker login --username AWS --password-stdin "$registry" >/dev/null
    docker pull -q "$registry/baton-backend:$backend"
    docker pull -q "$registry/baton-frontend:$frontend"
    docker logout "$registry" >/dev/null
    systemd-run --unit=baton-load-site --property=RemainAfterExit=yes --working-directory="$PWD" \
        /bin/bash infra/scripts/tests/check-https.sh \
        "$registry/baton-backend:$backend" "$registry/baton-frontend:$frontend" --load-ec2
    for _ in {1..180}; do
        if [[ -s /run/baton-load-ca.crt ]]; then
            # 공개 CA만 실행기로 복사한다. 직전 Docker 출력과 행이 섞이지 않도록 분리한다.
            echo
            base64 -w0 /run/baton-load-ca.crt
            echo
            return
        fi
        systemctl is-active --quiet baton-load-site
        sleep 2
    done
    return 1
}

case "${1:-}" in
    target) shift; start_target "$@" ;;
    sample)
        [[ -f /run/baton-load-target || -f /run/baton-load-runner ]]
        timedatectl show -p NTPSynchronized --value | grep -qx yes
        systemd-run --unit=baton-load-stats /usr/bin/python3 "$PWD/$load/sample.py" sample
        ;;
    runner)
        [[ -f /run/baton-load-runner ]]
        export SSL_CERT_FILE=/run/baton-load-ca.crt
        echo "$2" | base64 -d > "$SSL_CERT_FILE"
        openssl x509 -in "$SSL_CERT_FILE" -noout -checkend 600 >/dev/null
        bash "$load/run.sh" ec2
        ;;
    report)
        [[ $2 =~ ^[0-9]{13}$ ]]
        python3 "$load/sample.py" "$2"
        systemctl stop baton-load-stats
        ;;
    finish)
        [[ -f /run/baton-load-target ]]
        touch /run/baton-load-done
        for _ in {1..65}; do
            systemctl is-active --quiet baton-load-site
            if [[ $(systemctl show baton-load-site --property=SubState --value) == exited ]]; then
                [[ $(systemctl show baton-load-site --property=Result --value) == success ]]
                [[ -z $(docker ps -aq --filter name=baton-tls-) ]]
                systemctl stop baton-load-site
                echo '임시 서비스 정리 확인'
                exit 0
            fi
            sleep 2
        done
        exit 1
        ;;
    *) exit 2 ;;
esac
