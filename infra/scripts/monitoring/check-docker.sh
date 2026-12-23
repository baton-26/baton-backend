#!/bin/bash
# 호스트 경로·포트·네트워크 없이 임시 Compose 한 개에서 Docker 출력 형식을 검증한다.
set -euo pipefail
cd "$(dirname "$0")"
project="baton-monitoring-test-$(date +%s)-$$"
# 고정한 PostgreSQL 이미지의 셸만 사용한다. DB를 시작하거나 데이터 볼륨을 공유하지 않는다.
fixture() {
    docker compose --env-file /dev/null -p "$project" -f - "$@" <<'YAML'
services:
  nginx:
    image: postgres:18.7-trixie@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1
    entrypoint: ["/bin/sh", "-c", "echo 'GET 502 upstream=502 duration=0.2' && exec sleep 60"]
    network_mode: none
    logging:
      driver: local
    healthcheck:
      test: ["CMD", "true"]
      interval: 1s
      timeout: 1s
      retries: 3
YAML
}
trap 'fixture down -v --timeout 1' EXIT
fixture up -d --wait --wait-timeout 20 --pull never
python3 -B - "$project" <<'PY'
import sys
import time
import collector

collector.SERVICES = {"nginx": sys.argv[1].removeprefix("baton-")}
containers = collector.running_services()
assert collector.container_health(containers) == {"NginxHealthy": 1}
assert collector.count_logs(containers["nginx"], int(time.time()) + 1, collector.ACCESS) == 1
print("Docker labels, health and log counts OK")
PY
