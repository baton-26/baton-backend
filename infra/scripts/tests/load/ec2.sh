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

# 대상 전용 서버에서 한 번만 인증한다. 실행별 저장소의 불변 이미지와 커밋 라벨을 대조한다.
prepare_images() {
    local repository=$1 volume=$2 image ref registry=${1%/*}
    [[ -f /run/baton-load-target && $(hostname -I) == *"10.74.3.10 "* && ! -e /opt/baton ]]
    [[ $# == 4 || $# == 5 ]]
    [[ $repository =~ ^[0-9]{12}\.dkr\.ecr\.ap-northeast-2\.amazonaws\.com/baton-load-[0-9a-f]{8}$ ]]
    shift 2
    for image in "$@"; do [[ $image =~ ^[0-9a-f]{40}@sha256:[0-9a-f]{64}$ ]]; done
    mount_test_disk "$volume"
    export DOCKER_CONFIG=/run/baton-load-auth
    mkdir -m 0700 "$DOCKER_CONFIG"
    trap 'rm -f "$DOCKER_CONFIG/config.json"' EXIT
    /snap/bin/aws ecr get-login-password --region ap-northeast-2 |
        docker login --username AWS --password-stdin "$registry" >/dev/null
    local index=0
    for image in "$@"; do
        index=$((index + 1))
        ref="$repository@${image#*@}"
        docker pull -q "$ref" >/dev/null
        [[ $(docker image inspect --format '{{.Os}}/{{.Architecture}} {{index .Config.Labels "org.opencontainers.image.revision"}}' "$ref") == "linux/amd64 ${image%@*}" ]]
        # 첫 회차의 임시 슬롯 태그를 지워도 다음 회차에 같은 로컬 이미지가 남아야 한다.
        docker tag "$ref" "$repository:cached-$index-${image%@*}"
        echo "$ref" >> images.tmp
    done
    docker logout "$registry" >/dev/null
    mv images.tmp images
}

# 두 회차가 같은 디스크와 같은 이미지 목록을 재사용한다. 가상 DB는 매번 새로 만든다.
start_target() {
    local -a images args
    [[ -f /run/baton-load-target && ! -e /opt/baton && ! -e /run/baton-load-ca.crt ]]
    mountpoint -q /data
    mapfile -t images < images
    if [[ $# == 0 && ${#images[@]} == 2 ]]; then
        args=(--load-ec2)
    else
        [[ $# == 4 && ${#images[@]} == 3 && $1 =~ ^(legacy|bluegreen)-[12]$ && $2 =~ ^(backend|frontend)$ ]]
        [[ $3 =~ ^(deploy|rollback)$ && $4 =~ ^(10|50|100)$ && ! -e "started-$1" ]]
        touch "started-$1"
        args=(--compare-ec2 "${1%-*}" "$2" "${images[2]}" "$3" "$4")
    fi
    systemd-run --unit=baton-load-site --property=RemainAfterExit=yes --working-directory="$PWD" \
        /bin/bash infra/scripts/tests/check-https.sh "${images[0]}" "${images[1]}" "${args[@]}"
    for _ in {1..180}; do
        if [[ -s /run/baton-load-ca.crt ]]; then
            if [[ $# == 4 ]]; then start_sampling "$1"; fi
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

# 일반 부하의 증원 구간과 섞이지 않도록 방식마다 독립된 표본을 남긴다.
start_sampling() {
    systemd-run --unit="baton-metrics-$1" --working-directory="$PWD" \
        /usr/bin/python3 -B "$PWD/$load/sample.py" observe "$PWD/metrics-$1"
}

case "${1:-}" in
    prepare) shift; prepare_images "$@" ;;
    target) shift; start_target "$@" ;;
    observe)
        [[ -f /run/baton-load-runner && $3 =~ ^(legacy|bluegreen)-[12]$ && ! -e $PWD/$3 ]]
        timedatectl show -p NTPSynchronized --value | grep -qx yes
        echo "$2" | base64 -d > /run/baton-load-ca.crt
        openssl x509 -in /run/baton-load-ca.crt -noout -checkend 600 >/dev/null
        start_sampling "$3"
        systemd-run --unit="baton-load-$3" --working-directory="$PWD" --property=RemainAfterExit=yes \
            --setenv=SSL_CERT_FILE=/run/baton-load-ca.crt /bin/bash "$PWD/$load/measure.sh" ec2 18443 "$4" "$5" "$PWD/$3"
        # 로그인 시간은 비교에서 제외한다. 5초 이상 정상 관측을 시작한 다음에 배포를 요청한다.
        timeout 330 bash -ec 'until [[ -s $1/events ]] && [[ $(grep -c "\"probe\",\"me\"" "$1/events") -ge 21 ]]; do
            systemctl is-active --quiet "baton-load-$1"
            sleep 0.2
        done' _ "$3"
        ;;
    switch)
        [[ -f /run/baton-load-target && -s /run/baton-load-ca.crt && ! -e /run/baton-load-switch ]]
        touch /run/baton-load-switch
        timeout 190 bash -ec 'until test -s /run/baton-load-timing; do
            systemctl is-active --quiet baton-load-site
            sleep 1
        done'
        cat /run/baton-load-timing
        ;;
    collect)
        [[ -f /run/baton-load-runner && $2 =~ ^(legacy|bluegreen)-[12]$ ]]
        timeout 200 bash -ec 'until [[ $(systemctl show "baton-load-$1" --property=SubState --value) == exited ]]; do
            systemctl is-active --quiet "baton-load-$1"
            sleep 1
        done' _ "$2"
        [[ $(systemctl show "baton-load-$2" --property=Result --value) == success && -s $2/report ]]
        systemctl stop "baton-load-$2"
        cat "$2/report"
        ;;
    window)
        [[ $2 =~ ^(legacy|bluegreen)-[12]$ && $3 =~ ^[0-9]{13}$ && $4 =~ ^[0-9]{13}$ ]]
        systemctl is-active --quiet "baton-metrics-$2"
        systemctl stop "baton-metrics-$2"
        python3 -B "$load/sample.py" window "$PWD/metrics-$2" "$3" "$4"
        ;;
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
                rm -f /run/baton-load-{ca.crt,db,switch,timing,done}
                echo '임시 서비스 정리 확인'
                exit 0
            fi
            sleep 2
        done
        exit 1
        ;;
    *) exit 2 ;;
esac
