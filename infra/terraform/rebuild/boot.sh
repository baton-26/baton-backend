#!/bin/bash
# 작업 도중 제어 연결을 잃었을 때의 안전장치다. 최종 정리는 별도 destroy로 확인한다.
set -euo pipefail
shutdown -P +55
export DEBIAN_FRONTEND=noninteractive
if ! snap list amazon-ssm-agent >/dev/null 2>&1; then
    snap install amazon-ssm-agent --classic
fi
snap start --enable amazon-ssm-agent
apt-get -o Acquire::Retries=4 update
apt-get -o Acquire::Retries=4 install -y --no-install-recommends curl jq
apt-get -o Acquire::Retries=4 install -y --no-install-recommends docker.io docker-compose-v2
systemctl enable --now docker
docker compose version
snap install aws-cli --classic
touch /run/baton-rebuild
