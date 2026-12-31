"""바톤 EC2에서 매분 실행한다. 앱 출력은 호스트 안에서 숫자로만 집계한다."""
import json
from pathlib import Path
import re
import shutil
import socket
import ssl
import subprocess
import sys
import time

HOME = Path("/opt/baton")
STATE = HOME / "state" / "backup"
HEALTH_STAMP = Path("/var/lib/systemd/timers/stamp-baton-backup@health.timer")
TLS_REQUIRED = Path("/var/lib/baton-monitoring/require-tls")
CLOUD_ID = Path("/var/lib/cloud/data/instance-id")
SERVICES = {"nginx": "app", "frontend": "app", "backend": "app", "postgres": "data", "redis": "data"}
ACCESS = re.compile(rb"[A-Z]+ ([1-5]\d\d) upstream=[0-9,: -]+ duration=\d+\.\d+")
SPRING_ERROR = re.compile(rb"^\d{4}-\d\d-\d\dT\S+\s+ERROR\s+")
API_PATH = "/api/v1/auth/me"


def run(*args, timeout=4, payload=None):
    """네트워크나 Docker가 지연돼도 다음 주기를 막지 않는다. 오류 원문도 남기지 않는다."""
    result = subprocess.run(args, input=payload, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                            check=True, timeout=timeout)
    return result.stdout


def aws(*args, entries):
    """CLI 2.36.29는 --cli-input-json을 두 번 읽는다. 배열 옵션만 표준 입력으로 전달한다."""
    return run("aws", "--region", "ap-northeast-2", "--no-cli-pager", "--output", "json",
               *args, "file:///dev/stdin", timeout=8, payload=json.dumps(entries).encode())


def memory_used():
    """Linux가 즉시 재사용할 수 있는 캐시까지 사용 중인 메모리로 계산하지 않는다."""
    values = {}
    for line in Path("/proc/meminfo").read_text().splitlines():
        name, value, *_ = line.split()
        values[name] = int(value)
    return round(100 * (1 - values["MemAvailable:"] / values["MemTotal:"]), 2)


def disk_used(path):
    """7-1의 여유 공간 검사와 같은 기준으로 루트와 데이터 디스크를 구분한다."""
    usage = shutil.disk_usage(path)
    return round(100 * (1 - usage.free / usage.total), 2)


def running_services():
    """같은 프로젝트에서 고유하게 실행 중인 서비스만 집계하고 실제 요청을 받는 앱을 찾는다."""
    template = ('{{.ID}} {{.Label "com.docker.compose.project"}} '
                '{{.Label "com.docker.compose.service"}} {{.Label "com.docker.compose.oneoff"}} '
                '{{.Label "kr.baton.routes"}}')
    results = {}
    routed = False
    for row in run("docker", "ps", "--no-trunc", "--format", template).decode().splitlines():
        fields = row.split()
        if len(fields) not in (4, 5):
            continue
        cid, project, name, oneoff = fields[:4]
        logical = name.split("-")[0] if re.fullmatch(r"(backend|frontend)-(blue|green)", name) else name
        if (logical in SERVICES and project == "baton-" + SERVICES[logical]
                and oneoff.lower() == "false" and re.fullmatch("[0-9a-f]{64}", cid)):
            results.setdefault(name, []).append(cid)
            if name == "nginx" and len(fields) == 5:
                routed = True
    unique = {name: ids[0] for name, ids in results.items() if len(ids) == 1}
    targets = {name: name for name in SERVICES}
    if routed:
        # 중단된 전환에서는 디스크의 경로가 실제 프록시와 다를 수 있다. 임의의 후보로 대체하지 않는다.
        for app in ("backend", "frontend"):
            del targets[app]
        if "nginx" in unique:
            reply = run("docker", "exec", unique["nginx"], "wget", "-T", "2", "-qO-",
                        "http://127.0.0.1:8083/").decode()
            route = re.fullmatch(r"(backend(?:-blue|-green)?) (frontend(?:-blue|-green)?)", reply)
            if route:
                targets.update(backend=route[1], frontend=route[2])
    return {name: unique[service] for name, service in targets.items() if service in unique}


def container_health(containers):
    """Docker의 기존 상태 검사를 재사용한다. 환경변수와 healthcheck 출력은 읽지 않는다."""
    metrics = {name.capitalize() + "Healthy": 0 for name in SERVICES}
    if containers:
        template = "{{.Id}} {{if .State.Health}}{{.State.Health.Status}}{{else}}missing{{end}}"
        output = run("docker", "inspect", "--type", "container", "--format", template, *containers.values())
        results = dict(row.split() for row in output.decode().splitlines())
        for name, cid in containers.items():
            metrics[name.capitalize() + "Healthy"] = int(results.get(cid) == "healthy")
    return metrics


def recent_marker(kind, now, limit):
    """백업이 중단되거나 실패했다면 이전 성공 파일이 있어도 정상으로 처리하지 않는다."""
    if (STATE / f"{kind}.failed").exists():
        return False
    path = STATE / f"{kind}.ok"
    if not path.is_file():
        return False
    identity, timestamp = path.read_text().split()
    return identity.isdigit() and 0 <= now - int(timestamp) <= limit


def backup_health(now):
    """실패한 WAL 보관·적체는 기존 검사에 맡기고, 그 검사와 타이머의 중단까지 감지한다."""
    timers = [f"baton-backup@{job}.timer" for job in ("base", "dump", "health")]
    active = run("systemctl", "show", "-p", "ActiveState", "--value", *timers).split()
    status = run("systemctl", "show", "-p", "Result,ActiveState", "baton-backup@health.service").split()
    # 7-1은 Persistent=true다. 마지막으로 실제 타이머가 작동한 시각을 확인한다.
    fresh = HEALTH_STAMP.is_file() and 0 <= now - HEALTH_STAMP.stat().st_mtime <= 180
    ok = (active == [b"active"] * 3 and fresh and b"Result=success" in status
          and b"ActiveState=inactive" in status)
    return int(ok and all(recent_marker(job, now, 26 * 3600) for job in ("base", "dump")))


def wal_health(now):
    """유휴 DB도 WAL 전송기의 자체 생존 시각은 계속 새로 기록한다."""
    state = run("systemctl", "show", "-p", "ActiveState", "--value", "baton-wal.service")
    return int(state.strip() == b"active" and recent_marker("wal", now, 120))


def probe(path, tls):
    """로컬 Nginx로만 요청한다. 쿠키 없이 홈 200, 보호 API의 정상적인 로그인 요구를 확인한다."""
    base = "https://www.baton26.kr" if tls else "http://127.0.0.1:18080"
    connection = ["--connect-to", "::127.0.0.1:18443"] if tls else []
    data = run("curl", "-q", "-s", "--noproxy", "*", "--max-time", "4", *connection,
               "-H", "Accept: application/json" if path == API_PATH else "Accept: text/html",
               "-w", "\n%{http_code} %{time_total}", base + path, timeout=5)
    body, _, result = data.rpartition(b"\n")
    code, elapsed = result.split()
    healthy = code == b"200"
    if path == API_PATH:
        healthy = False
        if code == b"401":
            answer = json.loads(body)
            healthy = (isinstance(answer, dict) and answer.get("code") == "AUTH_LOGIN_REQUIRED"
                       and answer.get("instance") == path)
    return int(healthy), round(1000 * float(elapsed))


def tls_days():
    """설치 파일이 아닌 두 호스트에서 실제로 제시하는 인증서의 최소 잔여 일수를 구한다."""
    context = ssl.create_default_context()
    expiry = []
    for host in ("baton26.kr", "www.baton26.kr"):
        with socket.create_connection(("127.0.0.1", 18443), timeout=3) as sock:
            with context.wrap_socket(sock, server_hostname=host) as secure:
                expiry.append(ssl.cert_time_to_seconds(secure.getpeercert()["notAfter"]))
    return int((min(expiry) - time.time()) // 86400)


def count_logs(cid, end, pattern):
    """끝난 1분 구간만 집계한다. Docker 로그 원문과 요청 내용은 외부로 전송하지 않는다."""
    lines = run("docker", "logs", "--since", str(end - 60), "--until", str(end),
                "--tail", "5001", cid).splitlines()
    if len(lines) > 5000:
        raise ValueError("log sample truncated")
    if pattern is ACCESS:
        return sum(1 for row in lines if (match := ACCESS.fullmatch(row)) and match[1].startswith(b"5"))
    return sum(1 for row in lines if pattern.match(row))


def collect(now, *, remember_tls=False):
    """한 검사가 실패해도 다른 지표를 보낸다. 상태를 모르는 검사는 0건으로 대체하지 않는다."""
    failures = []
    values = {}

    def check(name, function, *args, fallback=None):
        """오류에 포함될 수 있는 경로, 요청 내용, AWS 응답 대신 고정한 검사명만 남긴다."""
        try:
            return function(*args)
        except (OSError, ValueError, KeyError, subprocess.SubprocessError):
            failures.append(name)
            return fallback

    values["MemoryUsed"] = check("memory", memory_used)
    values["RootUsed"] = check("root", disk_used, "/")
    _, volume = (HOME / "target").read_text().split()
    if check("mount", run, "/usr/local/sbin/baton-data", "check", volume) is not None:
        values["DataUsed"] = check("data", disk_used, "/data")
    containers = check("docker", running_services)
    if containers is not None:
        values.update(check("health", container_health, containers, fallback={}))
    values["BackupHealthy"] = check("backup", backup_health, now, fallback=0)
    values["WalHealthy"] = check("wal", wal_health, now, fallback=0)

    # HTTPS 준비 전에는 내부 HTTP만 확인한다. 한 번 활성화한 뒤에는 해제도 감시한다.
    active = (HOME / "enable-https").is_file()
    if remember_tls and active and not TLS_REQUIRED.exists():
        TLS_REQUIRED.touch(mode=0o600)
    tls = active or TLS_REQUIRED.exists()
    if tls:
        values["TlsDays"] = check("tls", tls_days, fallback=0)
    values["WebHealthy"], _ = check("home", probe, "/", tls, fallback=(0, None))
    values["ApiHealthy"], values["ApiLatencyMs"] = check("api", probe, API_PATH, tls, fallback=(0, None))

    end = int(now) // 60 * 60
    errors = None
    if containers and "nginx" in containers:
        values["Http5xx"] = check("nginx-log", count_logs, containers["nginx"], end, ACCESS)
    if containers and "backend" in containers:
        errors = check("backend-log", count_logs, containers["backend"], end, SPRING_ERROR)
    return {key: val for key, val in values.items() if val is not None}, errors, failures


def publish(instance, now, values, errors, failures):
    """고정한 숫자 집계 한 줄과 지표 묶음을 보낸다. 로그 발행 실패도 수집기 경보에 반영한다."""
    if not re.fullmatch(r"i-[0-9a-f]{17}", instance):
        raise ValueError("wrong instance")
    summary = dict(values, SpringErrors=errors, FailedChecks=failures)
    try:
        result = aws("logs", "put-log-events", "--log-group-name", "/baton/prod/monitoring",
                     "--log-stream-name", instance, "--log-events",
                     entries=[{"timestamp": int(now * 1000), "message": json.dumps(summary)}])
        if json.loads(result).get("rejectedLogEventsInfo"):
            failures.append("logs")
    except (OSError, ValueError, subprocess.SubprocessError):
        failures.append("logs")
    metrics = dict(values, CollectorHealthy=int(not failures))
    data = [{"MetricName": name, "Value": value,
             "Dimensions": [{"Name": "InstanceId", "Value": instance}]} for name, value in metrics.items()]
    aws("cloudwatch", "put-metric-data", "--namespace", "Baton/Production", "--metric-data", entries=data)


def main():
    """기본 동작은 로컬 점검이다. 설치된 타이머만 명시적으로 전송을 요청한다."""
    if sys.argv[1:] not in ([], ["--publish"]):
        raise ValueError("invalid arguments")
    now = time.time()
    values, errors, failures = collect(now, remember_tls=bool(sys.argv[1:]))
    if sys.argv[1:]:
        publish(CLOUD_ID.read_text().strip(), now, values, errors, failures)
    else:
        print(json.dumps(dict(values, SpringErrors=errors, FailedChecks=failures)))
    if failures:
        print("monitoring check failed: " + ", ".join(failures), file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    try:
        main()
    except Exception:
        print("monitoring collection or publishing failed", file=sys.stderr)
        sys.exit(1)
