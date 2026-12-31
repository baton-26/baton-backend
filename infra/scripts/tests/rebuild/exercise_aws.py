"""Terraform 훈련 상태와 실제 AWS가 일치할 때만 백업 복구와 웹 검사를 한 번 요청한다."""
import argparse
import base64
import hashlib
import io
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import tarfile
import time

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "load"))
from exercise import ROOT, aws, remote, require

TF = ROOT / "infra/terraform/rebuild"
TEST = "infra/scripts/tests/rebuild"


def target(run):
    """이름, 계정, 사설망, EC2 역할, 메타데이터 설정과 새 디스크를 대조한다."""
    state = json.loads(subprocess.check_output(["terraform", "output", "-json", "target"], cwd=TF))
    account = aws("sts", "get-caller-identity")["Account"]
    require(state["account"] == account, "wrong AWS account")
    name = "baton-rebuild-" + run
    tag = {"Key": "RebuildRun", "Value": name}
    instance, disk = state["instance"], state["disk"]
    require(re.fullmatch("i-[0-9a-f]{17}", instance) and re.fullmatch("vol-[0-9a-f]{17}", disk),
            "invalid test resources")
    response = aws("ec2", "describe-instances", "--instance-ids", instance)
    server, = response["Reservations"][0]["Instances"]
    require(tag in server["Tags"] and {"Key": "Environment", "Value": "rebuild"} in server["Tags"]
            and server["State"]["Name"] == "running" and server["InstanceType"] == "t3.medium"
            and server["PrivateIpAddress"] == "10.74.4.10" and server["VpcId"] == state["vpc"]
            and server["MetadataOptions"]["HttpTokens"] == "required"
            and server["MetadataOptions"]["HttpPutResponseHopLimit"] == 1
            and server["IamInstanceProfile"]["Arn"] == f"arn:aws:iam::{account}:instance-profile/{name}"
            and [g["GroupId"] for g in server["SecurityGroups"]] == [state["group"]], "wrong host")
    group, = aws("ec2", "describe-security-groups", "--group-ids", state["group"])["SecurityGroups"]
    require(tag in group["Tags"] and group["VpcId"] == state["vpc"] and not group["IpPermissions"],
            "inbound access")
    devices = server["BlockDeviceMappings"]
    require(len(devices) == 2 and all(item["Ebs"]["DeleteOnTermination"] for item in devices)
            and any(item["DeviceName"] == "/dev/sdf" and item["Ebs"]["VolumeId"] == disk
                    for item in devices), "unexpected disk mapping")
    volumes = aws("ec2", "describe-volumes", "--volume-ids",
                  *[item["Ebs"]["VolumeId"] for item in devices])["Volumes"]
    require(len(volumes) == 2 and all(
        tag in v["Tags"] and v["Encrypted"] and v["VolumeType"] == "gp3"
        and len(v["Attachments"]) == 1 and v["Attachments"][0]["InstanceId"] == instance
        and (v["Size"] == 30 and not v.get("SnapshotId") if v["VolumeId"] == disk else v["Size"] == 20)
        for v in volumes), "unexpected volume")
    return instance, disk, account


def upload():
    """상태 파일과 환경 파일을 제외하고 명시한 코드만 SSM 한도 내에서 전달한다."""
    files = {
        TEST: ["ec2.sh", "import.sh", "snapshot.py"],
        "infra/scripts/backup": ["storage.py", "postgres.py", "restore.py", "sandbox_db.py"],
        "infra/scripts/tests": ["check-https.sh"],
        "infra/scripts": ["runtime.sh", "deploy.sh"],
        "infra/docker": ["compose.app.yml", "compose.data.yml", "init-local.sql"],
        "infra/nginx": ["nginx.conf"],
        "infra/scripts/https": ["site.sh", "probe.sh", "nginx.conf", "compose.yml", "certificate.sh",
                                "search.yml", "public.yml"],
        "infra/terraform/prod": ["prepare-new-disk.sh"],
    }
    output = io.BytesIO()
    # 허용 목록은 짧은 ASCII 경로다. 파일마다 붙는 PAX 정밀 시각 헤더를 생략해 전달 한도를 지킨다.
    with tarfile.open(mode="w:gz", fileobj=output, format=tarfile.USTAR_FORMAT) as tar:
        for folder, names in files.items():
            for name in names:
                path = ROOT / folder / name
                require(path.is_file() and path.resolve() == path, "unsafe path")
                tar.add(path, arcname=f"{folder}/{name}", recursive=False)
    data = output.getvalue()
    packed = base64.b64encode(data).decode()
    require(len(packed) < 48000, "SSM bundle too large")
    commands = ["cloud-init status --wait >/dev/null", "test -f /run/baton-rebuild",
                "test ! -e /opt/baton", "mkdir -m 0700 /run/baton-rebuild-test", "cd /run/baton-rebuild-test"]
    commands += [f"echo {packed[i:i+3000]} >> pack.b64" for i in range(0, len(packed), 3000)]
    return commands + ["base64 -d pack.b64 > pack.gz",
                       f"echo '{hashlib.sha256(data).hexdigest()}  pack.gz' | sha256sum -c -",
                       "tar -xzf pack.gz"]


def main():
    """장애 시각은 생성 전 UTC 초로 고정한다. 외부 전환이 빠진 구간만 측정한다."""
    parser = argparse.ArgumentParser()
    for key in ("run", "backend", "frontend"):
        parser.add_argument("--" + key, required=True)
    parser.add_argument("--incident", type=int, required=True)
    opts = parser.parse_args()
    require(re.fullmatch("[a-f0-9]{8}", opts.run), "run id")
    require(all(re.fullmatch("[a-f0-9]{40}", sha) for sha in [opts.backend, opts.frontend]), "SHA")
    require(0 <= time.time() - opts.incident < 3600, "incident outside exercise")
    instance, disk, account = target(opts.run)
    print("REBUILD_TARGET_OK", flush=True)
    remote(instance, upload(), 600)
    print("REBUILD_BOOT_OK", flush=True)
    args = ["bash", f"/run/baton-rebuild-test/{TEST}/ec2.sh", instance, disk, account,
            str(opts.incident), opts.backend, opts.frontend]
    result = remote(instance, [shlex.join(args)], 1800)
    for marker in ["REBUILD_DISK_OK", "REBUILD_IMAGES_OK", "REBUILD_EMPTY_PRIVATE_TABLES_OK",
                   "REBUILD_WEB_OK", "REBUILD_CLEAN_OK"]:
        require(marker in result.splitlines(), "incomplete rebuild")
        print(marker)
    stats, = [json.loads(line) for line in result.splitlines() if line.startswith("{")]
    print(json.dumps(stats))
    print("elapsed_s", int(time.time()) - opts.incident)


if __name__ == "__main__":
    main()
