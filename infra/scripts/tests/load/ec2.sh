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
    browser)
        # 이 호스트에서만 한 차례 실행한다. 브라우저는 관리자 파일과 분리된 임시 사용자로 구동한다.
        [[ -f /run/baton-load-runner && $(hostname -I) == *"10.74.3.11 "* && ! -e /run/baton-web-check ]]
        echo "$2" | base64 -d > /run/baton-load-ca.crt
        openssl x509 -in /run/baton-load-ca.crt -noout -checkend 900 >/dev/null
        chmod 0644 /run/baton-load-ca.crt
        umask 022
        export DEBIAN_FRONTEND=noninteractive PLAYWRIGHT_BROWSERS_PATH=/opt/baton-check-browser
        dir=/run/baton-web-check
        install -d -m 0755 "$dir"
        install -m 0644 "$load/browser.py" "$dir/browser.py"
        install -d -m 0700 -o nobody "$dir/home"
        # Ubuntu 최소 이미지에서는 Playwright의 Node 실행기 자체가 libatomic.so.1을 먼저 필요로 한다.
        apt-get -o Acquire::Retries=2 install -y --no-install-recommends python3-venv libatomic1 > "$dir/install.log" 2>&1
        python3 -m venv /opt/baton-journey
        /opt/baton-journey/bin/pip install --only-binary=:all: playwright==1.66.1 >> "$dir/install.log" 2>&1
        /opt/baton-journey/bin/playwright --version
        /opt/baton-journey/bin/playwright install --with-deps --only-shell chromium >> "$dir/install.log" 2>&1
        cd "$dir"
        runuser -u nobody -- env -i PATH=/usr/bin:/bin HOME="$dir/home" \
            PLAYWRIGHT_BROWSERS_PATH="$PLAYWRIGHT_BROWSERS_PATH" \
            /opt/baton-journey/bin/python -B browser.py
        ;;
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
