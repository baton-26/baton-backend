#!/bin/bash
# 검증한 시스템 서비스만 최초 설치한다. AWS 전송, 타이머 활성화, 재설치는 별도 절차다.
set -euo pipefail
export PATH=/usr/local/bin:/usr/bin:/bin
umask 077
cd "$(dirname "$0")"
home=/opt/baton
units=/etc/systemd/system
[[ $EUID == 0 && -f $home/backup/server.py && ! -e $home/monitoring && ! -L $home/monitoring ]] || exit 2
exec 9>"$home/deploy.lock"
flock -w 120 9
for tool in curl python3 docker systemctl systemd-analyze systemd-run; do command -v "$tool" >/dev/null; done
for file in baton-monitoring.service baton-monitoring.timer; do
    [[ ! -e $units/$file && ! -L $units/$file ]] || exit 2
done
systemd-analyze verify ./baton-monitoring.service ./baton-monitoring.timer
# 직접 실행한 수집기는 AWS를 호출하지 않는다. 파일을 설치하기 전에 서비스 환경도 검사한다.
bash ./check-aws-cli.sh
# 설치 전에는 외부로 전송하지 않는다. 출력은 상태값뿐이며 기존 서비스를 정지하지 않는다.
python3 -B collector.py
install -d -m 0700 "$home/monitoring"
install -m 0600 collector.py "$home/monitoring/"
install -m 0644 baton-monitoring.service baton-monitoring.timer "$units/"
systemctl daemon-reload
