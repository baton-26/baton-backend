#!/bin/bash
# systemd 설정만 작성하고 문법을 검사한다. 호출자가 검증용 임시 경로 또는 설치 위치를 지정한다.
set -euo pipefail
units=${1:?}
# WAL 전송은 상주 프로세스다. 덤프나 기본 백업의 완료를 기다리지 않는다.
cat > "$units/baton-wal.service" <<'UNIT'
[Unit]
Description=Baton PostgreSQL WAL archive
Wants=network-online.target
After=docker.service network-online.target
RequiresMountsFor=/data

[Service]
Type=simple
UMask=0077
LimitCORE=0
Environment=PATH=/usr/local/bin:/usr/bin:/bin:/snap/bin
ExecStart=/usr/bin/env python3 -B /opt/baton/backup/server.py wal
Restart=always
RestartSec=10

[Install]
WantedBy=multi-user.target
UNIT

cat > "$units/baton-backup@.service" <<'UNIT'
[Unit]
Description=Baton PostgreSQL %i
Wants=network-online.target
After=docker.service network-online.target
RequiresMountsFor=/data

[Service]
Type=oneshot
UMask=0077
LimitCORE=0
Environment=PATH=/usr/local/bin:/usr/bin:/bin:/snap/bin
ExecStart=/usr/bin/env python3 -B /opt/baton/backup/server.py %i
TimeoutStartSec=2h
UNIT

# 중단 중 놓친 작업도 재부팅 뒤 실행한다. DB 검사 서비스는 매분 실행한다.
write_timer() {
    local job=$1 schedule=$2
    cat > "$units/baton-backup@$job.timer" <<UNIT
[Unit]
Description=Baton PostgreSQL $job schedule

[Timer]
Unit=baton-backup@$job.service
OnCalendar=$schedule
Persistent=true
AccuracySec=5s

[Install]
WantedBy=timers.target
UNIT
}
write_timer base '*-*-* 03:00:00 Asia/Seoul'
write_timer dump '*-*-* 03:30:00 Asia/Seoul'
write_timer health '*-*-* *:*:00'
chmod 0644 "$units"/baton-backup@{base,dump,health}.timer "$units/baton-backup@.service" "$units/baton-wal.service"
systemd-analyze verify "$units"/baton-backup@{base,dump,health}.timer "$units/baton-wal.service"
