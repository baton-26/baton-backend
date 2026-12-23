#!/bin/bash
# 운영자가 승인된 파일을 설치한다. PostgreSQL 설정, 재시작, 타이머 시작은 별도 절차다.
set -euo pipefail
umask 077
export PATH=/usr/local/bin:/usr/bin:/bin:/snap/bin
cd "$(dirname "$0")"
home=/opt/baton
units=/etc/systemd/system
exec 9>"$home/deploy.lock"
flock -w 120 9
[[ $EUID == 0 && -d $home/state && ! -e $home/backup ]]
command -v aws >/dev/null
python3 -B -c 'from server import production; production()[1].identity()'

# 기존 서비스나 타이머가 있으면 별도 검토한다. 문법 확인 전에는 설치 경로를 만들지 않는다.
staging=$(mktemp -d)
bash write-units.sh "$staging"
for file in "$staging"/*; do
    [[ ! -e "$units/${file##*/}" && ! -L "$units/${file##*/}" ]]
done
install -d -m 0700 "$home/backup" "$home/state/backup"
install -m 0600 server.py postgres.py storage.py notify.sh "$home/backup/"
install -m 0644 "$staging"/* "$units/"
systemctl daemon-reload
