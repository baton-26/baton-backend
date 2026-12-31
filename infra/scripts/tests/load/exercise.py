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

import results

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


def repository(account, run, url):
    """Terraform이 반환한 주소도 다시 검증한다. 일반 레지스트리나 다른 시험 주소는 받지 않는다."""
    require(re.fullmatch(r"[0-9]{12}", account) and re.fullmatch("[0-9a-f]{8}", run), "실행 번호 또는 계정 오류")
    expected = f"{account}.dkr.ecr.ap-northeast-2.amazonaws.com/baton-load-{run}"
    require(url == expected, "시험 ECR 불일치")
    return expected


def resolve_image(repo, kind, sha):
    """태그와 레지스트리의 소속을 대조한 후 SSM에는 SHA와 불변 다이제스트만 넘긴다."""
    require(kind in ("backend", "frontend") and re.fullmatch("[0-9a-f]{40}", sha), "이미지 태그 오류")
    tag = kind + "-" + sha
    name = repo.split("/")[1]
    images = aws("ecr", "describe-images", "--repository-name", name, "--image-ids", "imageTag=" + tag)
    item, = images["imageDetails"]
    digest = item.get("imageDigest", "")
    require(item["registryId"] == repo.split(".")[0] and item["repositoryName"] == name
            and tag in item["imageTags"] and re.fullmatch("sha256:[0-9a-f]{64}", digest), "시험 이미지 불일치")
    return sha + "@" + digest


def targets(run):
    """실행마다 상태, 계정, 서버별 태그, 사설 IP와 실제 새 EBS 연결을 대조한다."""
    state = json.loads(subprocess.check_output(["terraform", "output", "-json"], cwd=TF))
    ids, disk = state["instances"]["value"], state["test_volume"]["value"]
    name = "baton-load-" + run
    account = aws("sts", "get-caller-identity")["Account"]
    require(set(ids) == set(IPS) and len(set(ids.values())) == 2, "잘못된 실행 대상")
    require(re.fullmatch("vol-[0-9a-f]{17}", disk), "데이터 디스크 ID 오류")
    subnets = set()
    for role, instance in ids.items():
        response = aws("ec2", "describe-instances", "--instance-ids", instance)
        server, = response["Reservations"][0]["Instances"]
        tags = {item["Key"]: item["Value"] for item in server["Tags"]}
        require(tags.get("LoadRun") == name and tags.get("Environment") == "load-test"
                and tags.get("Name") == f"{name}-{role}" and server["State"]["Name"] == "running"
                and server["PrivateIpAddress"] == IPS[role] and tags.get("Project") == "baton"
                and server["InstanceId"] == instance and response["Reservations"][0]["OwnerId"] == account
                and server["IamInstanceProfile"]["Arn"] == f"arn:aws:iam::{account}:instance-profile/{name}-{role}", "시험 인스턴스 불일치")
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
    return ids, disk, repository(account, run, state["test_repository"]["value"])


def bundle(role, compare=False):
    """허용한 파일만 업로드한다. 디렉터리 전체, 운영 설정과 Terraform 상태는 제외한다."""
    require(role in IPS, "알 수 없는 호스트")
    files = [f"{LOAD}/{name}" for name in ("ec2.sh", "sample.py")]
    if role == "runner":
        files.append(f"{LOAD}/members.js")
        scripts = ("compare.js", "measure.sh", "results.py") if compare else ("scenario.js", "run.sh", "browser.py")
        files += [f"{LOAD}/{name}" for name in scripts]
    else:
        files += [f"{LOAD}/{name}" for name in ("site.yml", "private.yml", "fixture.yml", "fixture.sql", "target.sh")]
        files += ["infra/docker/" + name for name in ("compose.app.yml", "compose.data.yml", "init-local.sql")]
        files += ["infra/scripts/https/" + name for name in
                  ("site.sh", "probe.sh", "nginx.conf", "compose.yml", "certificate.sh", "search.yml", "public.yml")]
        files += ["infra/scripts/tests/check-https.sh", "infra/scripts/runtime.sh",
                  "infra/scripts/deploy.sh", "infra/nginx/nginx.conf", "infra/terraform/prod/prepare-new-disk.sh"]
        if compare:
            files.extend(["infra/scripts/tests/bluegreen.sh", f"{LOAD}/deployment.sh",
                          "infra/scripts/migrations/verify.py"])
            files += ["infra/scripts/bluegreen/" + name for name in
                      ("compose.yml", "jobs.yml", "bridge.sh", "rollout.sh", "routes.py")]
    out = io.BytesIO()
    with tarfile.open(fileobj=out, mode="w:gz") as tar:
        for name in files:
            src = ROOT / name
            require(src.is_file() and src.resolve() == src, "시험 파일 경로 오류")
            tar.add(src, arcname=name, recursive=False)
        if role == "target" and compare:
            # 기준 시점의 파일만 읽는다. 작업 트리와 운영 디렉터리를 체크아웃하지 않는다.
            sha = "30e3bd97caa4eba3f771c432ec74ddf96055e39a"
            for name in ("deploy.sh", "runtime.sh", "migrations/verify.py"):
                content = subprocess.check_output(["git", "show", f"{sha}:infra/scripts/{name}"], cwd=ROOT)
                info = tarfile.TarInfo(f"baseline/{sha}/{name}")
                info.size = len(content)
                tar.addfile(info, io.BytesIO(content))
    return out.getvalue()


def upload(role, compare=False):
    """SSM 크기 제한 안에서 순서대로 전송한 뒤 전체 체크섬을 대조해야만 압축을 푼다."""
    archive = bundle(role, compare)
    packed = base64.b64encode(archive).decode()
    batches = []
    for start in range(0, len(packed), 30000):
        lines = ["umask 077"]
        if start == 0:
            lines.append("cloud-init status --wait >/dev/null")
        lines += ["test ! -e /opt/baton", f"test -f /run/baton-load-{role}"]
        if start == 0:
            lines.append("mkdir -m 0700 /run/baton-load")
        lines.append("cd /run/baton-load")
        chunk = packed[start:start + 30000]
        lines += [f"echo {chunk[i:i+3000]} >> pack.b64" for i in range(0, len(chunk), 3000)]
        batches.append(lines)
    batches[-1] += ["base64 -d pack.b64 > pack.gz",
                    f"echo '{hashlib.sha256(archive).hexdigest()}  pack.gz' | sha256sum -c -",
                    "tar -xzf pack.gz"]
    return batches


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


def start_site(target, *args):
    """각 독립 시험에서 새로 만든 공개 인증서만 전달한다."""
    ca = invoke(target, "target", *args, seconds=420).splitlines()[-1]
    require(base64.b64decode(ca, validate=True).startswith(b"-----BEGIN CERTIFICATE-----"), "시험 CA 오류")
    return ca


def compare_pair(opts, ids, number):
    """동일 호스트에서 앱·가상 DB·세션을 매회 재생성하고, 두 번 모두 완결돼야 비교한다."""
    pair = {}
    target, runner = ids["target"], ids["runner"]
    order = ("bluegreen", "legacy") if opts.reverse else ("legacy", "bluegreen")
    # 두 번째 비교는 순서를 뒤집어 첫 실행의 캐시와 자원 상태 영향을 확인한다.
    if number == 2:
        order = order[::-1]
    for method in order:
        key = f"{method}-{number}"
        print(key, opts.compare, opts.outcome, "비교 시작", flush=True)
        try:
            ca = start_site(target, key, opts.compare, opts.outcome, str(opts.members))
            invoke(runner, "observe", ca, key, str(opts.members), opts.outcome, seconds=350)
            timing = json.loads(invoke(target, "switch", seconds=200))
            stats = json.loads(invoke(runner, "collect", key, seconds=210))
            require((timing["method"], timing["service"], timing["outcome"], stats["members"]) ==
                    (method, opts.compare, opts.outcome, opts.members), "측정 조건 불일치")
            pair[method] = results.checked_result(stats, timing)
            for role, instance in ids.items():
                usage = invoke(instance, "window", key, str(stats["home"]["firstMs"]), str(stats["home"]["lastMs"]))
                pair[method][role] = json.loads(usage)
        finally:
            print(invoke(target, "finish", seconds=160))
        print(json.dumps(dict(pair[method], pair=number)), flush=True)
    print(json.dumps(dict(results.compare(pair["legacy"], pair["bluegreen"]), pair=number)), flush=True)


def exercise(opts):
    """실행 조건을 먼저 검사한다. 실제 서버 생성과 삭제는 별도 승인 절차에서만 수행한다."""
    require(re.fullmatch("[0-9a-f]{8}", opts.run), "시험 식별자 오류")
    for sha in (opts.backend, opts.frontend):
        require(re.fullmatch("[0-9a-f]{40}", sha), "커밋 ID 오류")
    if opts.compare:
        require(not opts.browser and re.fullmatch("[0-9a-f]{40}", opts.candidate or "")
                and opts.candidate != getattr(opts, opts.compare), "서로 다른 두 버전의 격리 시험만 허용합니다.")
    else:
        require(not (opts.candidate or opts.reverse or opts.pairs != 1 or opts.outcome == "rollback" or opts.members != 10),
                "비교 옵션에는 --compare가 필요합니다.")
    ids, disk, repo = targets(opts.run)
    images = [resolve_image(repo, kind, getattr(opts, kind)) for kind in ("backend", "frontend")]
    if opts.compare:
        images.append(resolve_image(repo, opts.compare, opts.candidate))
    for role, instance in ids.items():
        print(role, "설치 확인 및 시험 파일 전달", flush=True)
        for batch in upload(role, bool(opts.compare)):
            remote(instance, batch, 420)
    print("임시 EBS 준비 및 시험 이미지 고정", flush=True)
    invoke(ids["target"], "prepare", repo, disk, *images, seconds=600)
    if opts.compare:
        for number in range(1, opts.pairs + 1):
            compare_pair(opts, ids, number)
        return
    try:
        ca = start_site(ids["target"])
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
    parser.add_argument("--compare", choices=("frontend", "backend"), help="앱 하나씩 두 방식 비교")
    parser.add_argument("--candidate", help="교체할 앱의 후보 커밋 SHA")
    parser.add_argument("--members", type=int, default=10, choices=(10, 50, 100))
    parser.add_argument("--outcome", default="deploy", choices=("deploy", "rollback"))
    parser.add_argument("--pairs", type=int, choices=(1, 2), default=1, help="같은 서버에서 비교할 쌍의 수")
    parser.add_argument("--reverse", action="store_true", help="Blue-Green을 먼저 측정")
    for key in ("run", "backend", "frontend"):
        parser.add_argument("--" + key, required=True)
    exercise(parser.parse_args())
