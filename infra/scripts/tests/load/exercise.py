"""임시 Terraform 출력과 EC2를 대조한 뒤 시험 파일과 공개 CA만 SSM으로 전달한다."""
import argparse
import base64
import hashlib
import io
import json
import re
import shlex
import subprocess
import tarfile
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
TF = ROOT / "infra/terraform/load-test"
LOAD = "infra/scripts/tests/load"
IPS = {"runner": "10.74.3.11", "target": "10.74.3.10"}


def require(ok, reason):
    """입력·서버 검사를 통과하지 못하면 관리 명령을 보내지 않는다."""
    if not ok:
        raise RuntimeError(reason)


def aws(*args):
    """자격 증명은 CLI의 현재 프로필에서만 가져온다."""
    cmd = ["aws", "--region", "ap-northeast-2", "--no-cli-pager", "--output", "json", *args]
    return json.loads(subprocess.check_output(cmd, text=True, timeout=60))


def targets(run):
    """실행마다 상태, 계정, 서버별 태그, 사설 IP와 실제 새 EBS 연결을 대조한다."""
    state = json.loads(subprocess.check_output(["terraform", "output", "-json"], cwd=TF))
    ids, disk = state["instances"]["value"], state["test_volume"]["value"]
    account = aws("sts", "get-caller-identity")["Account"]
    require(set(ids) == set(IPS) and len(set(ids.values())) == 2, "잘못된 실행 대상")
    require(re.fullmatch("vol-[0-9a-f]{17}", disk), "데이터 디스크 ID 오류")
    subnets = set()
    for role, instance in ids.items():
        response = aws("ec2", "describe-instances", "--instance-ids", instance)
        server, = response["Reservations"][0]["Instances"]
        tags = {item["Key"]: item["Value"] for item in server["Tags"]}
        name = "baton-load-" + run
        require(tags.get("LoadRun") == name and tags.get("Environment") == "load-test"
                and tags.get("Name") == f"{name}-{role}" and server["State"]["Name"] == "running"
                and server["PrivateIpAddress"] == IPS[role], "시험 인스턴스 불일치")
        subnets.add(server["SubnetId"])
        if role == "target":
            require(any(dev["DeviceName"] == "/dev/sdf" and dev["Ebs"]["VolumeId"] == disk
                        and dev["Ebs"]["DeleteOnTermination"] for dev in server["BlockDeviceMappings"]),
                    "임시 EBS 연결 불일치")
    require(len(subnets) == 1, "시험 서버의 서브넷이 다릅니다.")
    volume, = aws("ec2", "describe-volumes", "--volume-ids", disk)["Volumes"]
    require(volume["Size"] == 30 and volume["Encrypted"] and not volume.get("SnapshotId")
            and len(volume["Attachments"]) == 1 and volume["Attachments"][0]["InstanceId"] == ids["target"]
            and {"Key": "LoadRun", "Value": name} in volume["Tags"], "새 시험 디스크가 아닙니다.")
    return ids, disk, account


def bundle(role):
    """허용한 파일만 업로드한다. 디렉터리 전체, 운영 설정과 Terraform 상태는 제외한다."""
    files = [f"{LOAD}/{name}" for name in ("ec2.sh", "sample.py")]
    if role == "runner":
        files += [f"{LOAD}/scenario.js", f"{LOAD}/run.sh", f"{LOAD}/browser.py"]
    else:
        files += [f"{LOAD}/{name}" for name in ("site.yml", "private.yml", "fixture.yml", "fixture.sql", "target.sh")]
        files += ["infra/docker/" + name for name in ("compose.app.yml", "compose.data.yml", "init-local.sql")]
        files += ["infra/scripts/https/" + name for name in
                  ("site.sh", "probe.sh", "nginx.conf", "compose.yml", "certificate.sh", "search.yml", "public.yml")]
        files += ["infra/scripts/tests/check-https.sh", "infra/scripts/runtime.sh",
                  "infra/scripts/deploy.sh", "infra/nginx/nginx.conf", "infra/terraform/prod/prepare-new-disk.sh"]
    out = io.BytesIO()
    with tarfile.open(fileobj=out, mode="w:gz") as tar:
        for name in files:
            src = ROOT / name
            require(src.is_file() and src.resolve() == src, "시험 파일 경로 오류")
            tar.add(src, arcname=name, recursive=False)
    return out.getvalue()


def upload(role):
    """부팅 완료를 기다리고 /run 아래에 검증한 일회용 묶음을 푼다."""
    archive = bundle(role)
    packed = base64.b64encode(archive).decode()
    require(len(packed) < 48000, "SSM 묶음 크기 초과")
    commands = ["cloud-init status --wait >/dev/null", f"test -f /run/baton-load-{role}",
                "test ! -e /opt/baton", "mkdir -m 0700 /run/baton-load", "cd /run/baton-load"]
    commands += [f"echo {packed[i:i+3000]} >> pack.b64" for i in range(0, len(packed), 3000)]
    commands += ["base64 -d pack.b64 > pack.gz",
                 f"echo '{hashlib.sha256(archive).hexdigest()}  pack.gz' | sha256sum -c -",
                 "tar -xzf pack.gz"]
    return commands


def remote(instance, commands, seconds=60):
    """고정된 단일 서버의 완료 여부를 기다린다. 실패한 명령의 본문은 로그로 복사하지 않는다."""
    params = {"commands": ["set -eu", *commands], "executionTimeout": [str(seconds)]}
    with tempfile.NamedTemporaryFile(mode="w") as file:
        json.dump(params, file)
        file.flush()
        result = aws("ssm", "send-command", "--instance-ids", instance, "--document-name",
                     "AWS-RunShellScript", "--timeout-seconds", "60", "--parameters", "file://" + file.name)
    command = result["Command"]["CommandId"]
    deadline = time.monotonic() + seconds + 60
    while time.monotonic() < deadline:
        time.sleep(5)
        result = aws("ssm", "get-command-invocation", "--command-id", command, "--instance-id", instance)
        if result["Status"] in ("Pending", "InProgress", "Delayed"):
            continue
        output = result["StandardOutputContent"].strip()
        if result["Status"] != "Success":
            if output.startswith('{"startMs":'):
                print(output)
            raise RuntimeError(f"SSM {command} {result['Status']}, exit {result['ResponseCode']}")
        return output
    raise TimeoutError(command)


def invoke(instance, *args, seconds=60):
    """저장소에 있는 시험용 진입점에만 검증된 인자를 전달한다."""
    script = "/run/baton-load/" + LOAD + "/ec2.sh"
    return remote(instance, [shlex.join(["/bin/bash", script, *args])], seconds)


def exercise(opts):
    """자동 생성·삭제는 수행하지 않는다. 측정 후 앱과 두 시험 계정의 상태를 재확인한다."""
    require(re.fullmatch("[0-9a-f]{8}", opts.run), "시험 식별자 오류")
    for sha in (opts.backend, opts.frontend):
        require(re.fullmatch("[0-9a-f]{40}", sha), "커밋 ID 오류")
    ids, disk, account = targets(opts.run)
    for role, instance in ids.items():
        print(role, "설치 확인 및 시험 파일 전달", flush=True)
        remote(instance, upload(role), 420)
    registry = account + ".dkr.ecr.ap-northeast-2.amazonaws.com"
    print("임시 EBS 준비 및 격리 서비스 시작", flush=True)
    ca = invoke(ids["target"], "target", registry, opts.backend, opts.frontend, disk, seconds=600).splitlines()[-1]
    try:
        require(base64.b64decode(ca, validate=True).startswith(b"-----BEGIN CERTIFICATE-----"), "시험 CA 오류")
        if opts.browser:
            print("브라우저 회원별 단일 방문 관찰 (k6 실행 전)", flush=True)
            try:
                print(invoke(ids["runner"], "browser", ca, seconds=360), flush=True)
            except (RuntimeError, TimeoutError) as error:
                print("브라우저 비교 미완료", error, flush=True)
                # 실행 시간이 겹칠 수 있는 경우에는 측정하지 않는다.
                if isinstance(error, TimeoutError) or "TimedOut" in str(error):
                    raise
        for instance in ids.values():
            invoke(instance, "sample")
        print("100개 계정 순차 로그인과 10·50·100명 조회 시작", flush=True)
        stats = json.loads(invoke(ids["runner"], "runner", ca, seconds=600))
        print(json.dumps(stats), flush=True)
        start = str(stats["startMs"])
        for role, instance in ids.items():
            print(role, invoke(instance, "report", start), flush=True)
    finally:
        print(invoke(ids["target"], "finish", seconds=160))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--browser", action="store_true", help="부하 시험 전 공개 웹과 격리 웹의 단일 회원 흐름을 관찰")
    for key in ("run", "backend", "frontend"):
        parser.add_argument("--" + key, required=True)
    exercise(parser.parse_args())
