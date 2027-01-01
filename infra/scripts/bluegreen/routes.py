"""공통 배포 잠금 안에서 Nginx의 실제 연결, 이미지와 마지막 정상 상태를 대조한다."""
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time

APPS = ("backend", "frontend")
SHA = r"[a-f0-9]{40}"
SCRIPTS = Path(__file__).resolve().parent.parent
ACTIVE_PATH = "/etc/nginx/baton-routes/active.conf"
INCLUDE = f"    include {ACTIVE_PATH};"
ROUTE_DELAYS = (0.1, 0.2, 0.4)
ORIGINAL = """    upstream web {
        zone web 64k;
        server frontend:3000 resolve;
    }
    upstream api {
        zone api 64k;
        server backend:8080 resolve;
    }"""


def require(valid, message):
    """검증 실패를 최적화 옵션과 무관하게 중단하고 원문 출력은 피한다."""
    if not valid:
        raise ValueError(message)


def atomic(path, data, mode=0o600):
    """같은 파일시스템에서 파일과 디렉터리를 동기화해 중단 시 이전 또는 새 파일만 남긴다."""
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
        try:
            tmp.write(data.encode())
            tmp.flush()
            os.fchmod(tmp.fileno(), mode)
            os.fsync(tmp.fileno())
            os.replace(tmp.name, path)
            sync_directory(path.parent)
        finally:
            Path(tmp.name).unlink(missing_ok=True)


def sync_directory(directory):
    """전원 중단에 대비해 파일 이름 변경도 디스크에 반영한다."""
    fd = os.open(directory, os.O_DIRECTORY | os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def nginx_config():
    """단일 배포 설정은 건드리지 않고 전환용 프록시에서만 두 웹 위치를 구분한다."""
    template = (SCRIPTS / "https/nginx.conf").read_text()
    static = "location /_next/static/ {\n            proxy_pass http://web;"
    page = "proxy_buffering off;\n            proxy_pass http://web;"
    require(all(template.count(part) == 1 for part in (ORIGINAL, static, page)),
            "HTTPS 원본의 연결 대상이 달라졌습니다.")
    return (template.replace(ORIGINAL, INCLUDE)
            .replace(static, static.replace("http://web", "http://$asset_peer"))
            .replace(page, "proxy_buffering off;\n            if ($stale_write) { return 409; }\n"
                           "            proxy_pass http://$page_peer;"))


def web_routes(version):
    """브라우저가 보낸 주소를 해석하지 않는다. 검증된 직전 SHA에만 고정 upstream을 허용한다."""
    retained = version.get("compat")
    previous = assets = pages = writes = ""
    if retained:
        old = retained["service"]
        sha = retained["sha"]
        previous = f"""    upstream prior_web {{
        zone {old.replace('-', '_')} 64k;
        server {old}:3000 resolve;
    }}
"""
        assets = f'        "{sha}" prior_web;'
        # 새 문서·일반 GET과 Spring API가 브라우저의 이전 버전을 따라가지 않게 한다.
        pages = f"""        "GET:{sha}:1:" prior_web;
        ~^POST:{sha}:[^:]*:.+ prior_web;"""
        writes = f'        "POST:{sha}" 0;'
    # GET, 전체 SHA와 RSC 표시를 합친 키는 기본 64바이트 해시 버킷에 들어가지 않는다.
    return f"""    map_hash_bucket_size 128;
{previous}    map $arg_dpl $asset_peer {{
        default web;
{assets}
    }}
    map "$request_method:$http_x_deployment_id:$http_rsc:$http_next_action" $page_peer {{
        default web;
{pages}
    }}
    map "$request_method:$http_x_deployment_id" $stale_write {{
        default 0;
        "POST:{version['sha']}" 0;
{writes}
        ~^POST:.+ 1;
    }}"""


def names(pair):
    """항상 백엔드와 프론트엔드 순서로 실제 서비스 이름을 반환한다."""
    return " ".join(pair[app]["service"] for app in APPS)


def upstreams(pair):
    """두 앱을 한 파일로 게시한다. 이전 worker와 새 worker가 DNS 상태를 공유하지 않게 한다."""
    api, web = names(pair).split()
    prior = "location = /prior { proxy_pass http://prior_web/; }" if "compat" in pair["frontend"] else ""
    return f"""    upstream web {{
        zone {web.replace('-', '_')} 64k;
        server {web}:3000 resolve;
    }}
    upstream api {{
        zone {api.replace('-', '_')} 64k;
        server {api}:8080 resolve;
    }}
{web_routes(pair['frontend'])}
    # Next의 공고 공개 여부 확인만 내부망에서 받는다. 쿠키와 요청 본문은 전달하지 않는다.
    server {{
        listen 8084;
        access_log off;
        location ~ ^/api/v1/public-jobs/[0-9]+$ {{
            limit_except GET {{ deny all; }}
            proxy_pass_request_headers off;
            proxy_pass_request_body off;
            proxy_set_header Host www.baton26.kr;
            proxy_pass http://api;
        }}
        location / {{ return 404; }}
    }}
    # 호스트에 공개하지 않는다. 새 연결의 실제 목적지는 응답 헤더로만 검사한다.
    server {{
        listen 127.0.0.1:8083;
        access_log off;
        location = / {{ return 200 "{api} {web}"; }}
        proxy_hide_header X-Baton-Peer;
        add_header X-Baton-Peer $upstream_addr always;
        proxy_set_header Host www.baton26.kr;
        proxy_connect_timeout 2s;
        proxy_read_timeout 4s;
        location = /backend {{ proxy_pass http://api/actuator/health; }}
        location = /frontend {{ proxy_pass http://web/; }}
        {prior}
    }}
"""


def check_version(app, version, *, allow_compat=False):
    """임의의 DNS 이름이나 설정 문법이 Nginx로 전달되지 않게 한다."""
    fields = {"service", "sha"}
    if allow_compat and app == "frontend" and isinstance(version, dict) and "compat" in version:
        fields.add("compat")
        old = version["compat"]
        require(isinstance(old, dict) and set(old) == {"service", "sha", "id", "current", "proxy"},
                "이전 프론트 기록 오류")
        check_version(app, dict(service=old["service"], sha=old["sha"]))
        ids = [old[key] for key in ("id", "current", "proxy")]
        require(old["service"] != version["service"] and old["sha"] != version["sha"]
                and len(set(ids)) == 3 and all(re.fullmatch("[a-f0-9]{64}", cid) for cid in ids),
                "프론트 버전 또는 ID 중복")
    require(isinstance(version, dict) and set(version) == fields
            and version["service"] in (app, app + "-blue", app + "-green")
            and re.fullmatch(SHA, version["sha"]), "잘못된 배포 버전입니다.")


def validate(state):
    """진행 중인 전환은 한 앱으로 제한하며 최초 이전은 기존 서비스 두 개만 허용한다."""
    fields = {"phase", "active", "previous", "pending"}
    if "drain" in state:
        fields.add("drain")
        check_drain(state)
    elif state["phase"] == "draining":
        raise ValueError("정리할 앱 정보가 없습니다.")
    require(set(state) == fields
            and state["phase"] in ("installing", "ready", "switching", "restoring", "draining", "detaching")
            and set(state["active"]) == set(state["previous"]) == set(APPS), "상태 파일 형식 오류")
    for app in APPS:
        check_version(app, state["active"][app], allow_compat=True)
        if state["previous"][app] is not None:
            check_version(app, state["previous"][app])
    pending = state["pending"]
    if state["phase"] == "switching":
        require(isinstance(pending, dict) and len(pending) == 1, "전환 대상을 확인하세요.")
        app, version = next(iter(pending.items()))
        require(app in APPS, "전환 대상 앱이 잘못되었습니다.")
        check_version(app, version, allow_compat=True)
        require("compat" not in state["active"][app], "보관 중인 버전을 먼저 분리하세요.")
        if "compat" in version:
            old = version["compat"]
            require("drain" in state and state["active"][app] == dict(service=old["service"], sha=old["sha"])
                    and old["proxy"] == state["drain"]["proxy"]
                    and old["id"] == state["drain"]["slots"][old["service"]]
                    and old["current"] == state["drain"]["slots"][version["service"]],
                    "전환 대상과 보존할 프론트가 다릅니다.")
        require(version["service"] != state["active"][app]["service"], "활성 슬롯은 변경할 수 없습니다.")
    else:
        require(pending is None, "미완료 전환이 있습니다.")
    if state["phase"] in ("installing", "restoring"):
        require(names(state["active"]) == "backend frontend" and "compat" not in state["active"]["frontend"],
                "기존 두 서비스가 필요합니다.")
    if state["phase"] == "detaching":
        require("compat" in state["active"]["frontend"], "분리할 이전 프론트가 없습니다.")


def drain_app(record):
    """4단계의 백엔드 정리 기록도 서비스 이름으로 같은 방식으로 판별한다."""
    return "frontend" if any(name.startswith("frontend") for name in record["slots"]) else "backend"


def check_drain(state):
    """배포 잠금 안에서 기록한 한 앱의 두 슬롯과 프록시만 자동 정리 대상으로 인정한다."""
    record = state["drain"]
    require(isinstance(record, dict) and set(record) == {"proxy", "workers", "slots", "retire"},
            "정리 기록 형식 오류")
    require(isinstance(record["slots"], dict), "슬롯 기록 오류")
    app = drain_app(record)
    if state["phase"] == "switching":
        require(record["retire"] is None and set(state["pending"]) == {app}, "전환 대상 오류")
        other = state["pending"][app]
    else:
        require(state["phase"] == "draining", "정리 단계 오류")
        other = record["retire"]
    check_version(app, other, allow_compat=state["phase"] == "switching")
    require(app != "frontend" or "compat" not in state["active"]["frontend"], "보존 중인 프론트 정리 금지")
    services = {state["active"][app]["service"], other["service"]}
    slots = record["slots"]
    require(isinstance(slots, dict) and len(services) == 2 and set(slots) == services, "슬롯 구분 오류")
    ids = [record["proxy"], *slots.values()]
    require(all(isinstance(cid, str) and re.fullmatch("[a-f0-9]{64}", cid) for cid in ids)
            and len(set(ids)) == 3, "정리 대상 ID 오류")
    workers = record["workers"]
    require(isinstance(workers, list) and (workers or state["phase"] == "switching")
            and all(type(pid) is int and pid > 1 for pid in workers),
            "이전 Nginx 프로세스 기록 오류")


class OwnerNotVisible(ValueError):
    """호스트에 게시한 담당 파일이 컨테이너에서 아직 보이지 않는 경우만 구분한다."""


class RouteNotVisible(ValueError):
    """읽기 전용 검사에서 컨테이너의 active.conf만 찾지 못한 경우다."""


def docker(*args, headers=False, timeout=10):
    """Docker의 필요한 필드만 조회한다. 앱 응답 본문이나 환경변수는 수집하지 않는다."""
    result = subprocess.run(["docker", *args], capture_output=True, timeout=timeout)
    if result.returncode:
        # 인수와 표준 오류에는 식별 정보가 들어갈 수 있어 고정 명령의 이름만 전달한다.
        operation = args[2] if args[0] == "exec" else args[0]
        if operation == "sh" and result.returncode == 42 and b"No such file or directory" in result.stderr:
            raise OwnerNotVisible("컨테이너에서 정기 작업 담당 파일을 찾을 수 없습니다.")
        # 다른 include·인증서의 누락이나 reload 실패를 공유 디렉터리의 반영 지연으로 오인하지 않는다.
        if args[0] == "exec" and result.returncode == 1:
            missing = f"sha256sum: can't open '{ACTIVE_PATH}': No such file or directory"
            if args[2:] == ("sha256sum", ACTIVE_PATH) and result.stderr.strip() == missing.encode():
                raise RouteNotVisible("내용 대조")
            missing = f'open() "{ACTIVE_PATH}" failed (2: No such file or directory)'
            if args[2:] == ("nginx", "-t") and missing.encode() in result.stderr:
                raise RouteNotVisible("nginx -t")
        raise ValueError(f"Docker {operation} 실패 (종료 {result.returncode})")
    return (result.stderr if headers else result.stdout).decode().strip()


class Routes:
    """배포 정상 기록과 Nginx에 게시되는 연결 정보를 서로 다른 파일에 보존한다."""

    def __init__(self, home, project, registry):
        """기존 배포 도구의 프로젝트와 이미지 저장소를 사용한다."""
        self.home = Path(home)
        self.project = project
        self.registry = registry
        self.state = self.home / "state/bluegreen.json"
        self.owner = self.home / "state/jobs/owner"
        self.root = self.home / "state/routes"
        self.config = self.root / "nginx.conf"
        self.peers = self.root / "peers/active.conf"

    def read(self):
        """심볼릭 링크나 불완전한 상태는 자동 복구 대상으로 추측하지 않는다."""
        require(self.state.is_file() and not self.state.is_symlink(), "저장한 전환 상태가 없습니다.")
        state = json.loads(self.state.read_text())
        validate(state)
        return state

    def save(self, state):
        """활성 쌍과 직전 이력, 전환 단계가 서로 어긋나지 않게 한 번에 저장한다."""
        validate(state)
        atomic(self.state, json.dumps(state, sort_keys=True) + "\n")

    def container(self, service):
        """지정 프로젝트의 실제 서비스 한 개만 선택한다. 일회용 검사 컨테이너는 제외한다."""
        rows = docker("ps", "--no-trunc", "--filter", "label=com.docker.compose.project=" + self.project,
                      "--filter", "label=com.docker.compose.service=" + service,
                      "--format", '{{.ID}} {{.Label "com.docker.compose.oneoff"}}')
        ids = [row.split()[0] for row in rows.splitlines() if row.lower().endswith(" false")]
        require(len(ids) == 1 and re.fullmatch("[a-f0-9]{64}", ids[0]), service + " 실행 개수를 확인하세요.")
        return ids[0]

    def endpoints(self, pair):
        """건강 상태, SHA 태그와 이미지 ID가 모두 일치하는 앱의 edge 주소만 신뢰한다."""
        result = {}
        for app, port in zip(APPS, (8080, 3000)):
            version = pair[app]
            image = f"{self.registry}/baton-{app}:" + version["sha"]
            expected = docker("image", "inspect", "--format", "{{.Id}}", image)
            template = ('{{.State.Health.Status}} {{.Config.Image}} {{.Image}} '
                        '{{(index .NetworkSettings.Networks "' + self.project + '_edge").IPAddress}}')
            info = docker("inspect", "--format", template, self.container(version["service"])).split()
            require(len(info) == 4 and info[:3] == ["healthy", image, expected], app + " 이미지 또는 상태 불일치")
            result[app] = f"{info[3]}:{port}"
        return result

    def live(self, proxy):
        """디스크에서 읽은 값과 구분해 새 요청을 받는 worker의 서비스 이름을 읽는다."""
        return docker("exec", proxy, "wget", "-T", "3", "-qO-", "http://127.0.0.1:8083/")

    def verify(self, pair):
        """실행 중인 두 앱과 Nginx의 실제 연결 IP·포트 및 기존 HTTPS 검사를 대조한다."""
        require(self.config.read_text() == nginx_config() and self.peers.read_text() == upstreams(pair),
                "저장한 경로와 설정 파일이 다릅니다.")
        proxy = self.container("nginx")
        endpoints = self.endpoints(pair)
        retained = pair["frontend"].get("compat")
        if retained:
            require(proxy == retained["proxy"] and self.container(retained["service"]) == retained["id"]
                    and self.container(pair["frontend"]["service"]) == retained["current"],
                    "보존 중인 프론트 또는 프록시 교체")
            endpoints["prior"] = self.endpoints(pair | {"frontend": retained})["frontend"]
        for attempt in range(12):
            try:
                require(self.live(proxy) == names(pair), "활성 경로 불일치")
                for app, address in endpoints.items():
                    headers = docker("exec", proxy, "wget", "-T", "5", "-S", "-O", "/dev/null",
                                     "http://127.0.0.1:8083/" + app, headers=True)
                    peers = re.findall(r"(?im)^\s*X-Baton-Peer:\s*(\S+)", headers)
                    require(peers == [address], app + " 실제 연결 불일치")
                break
            except (subprocess.CalledProcessError, ValueError):
                if attempt == 11:
                    raise
                time.sleep(0.5)
        self.probe()

    def probe(self):
        """실제 대표 주소의 TLS·검색 인증·보호된 API 검사를 그대로 쓴다."""
        result = subprocess.run(["bash", SCRIPTS / "https/probe.sh", "all",
                                 self.home / "state/google-site-verification"], stdout=sys.stderr, timeout=100)
        require(result.returncode == 0, f"HTTPS 검사 실패 (종료 {result.returncode})")

    def prepare_jobs(self):
        """최초 단일 서비스에만 작업을 허용한다. 이미 존재하는 인계 정보는 덮어쓰지 않는다."""
        require(not self.state.exists() and not self.state.is_symlink(), "이미 이전한 서버입니다.")
        self.owner.parent.mkdir()
        self.owner.parent.chmod(0o755)
        atomic(self.owner, "backend\n", 0o644)

    def read_owner(self):
        """후보가 작업할 수 없는 경우와 담당 설정 자체가 손상된 경우를 구분한다."""
        require(self.owner.is_file() and not self.owner.is_symlink()
                and not self.owner.parent.is_symlink(), "정기 작업 담당 파일을 확인하세요.")
        return self.owner.read_text().strip()

    def check_worker(self, service, owner):
        """실행 중인 JVM의 슬롯과 읽기 전용 공유 디렉터리에서 보는 담당이 일치해야 한다."""
        worker = self.container(service)
        # Docker Desktop에서 호스트의 원자적 교체 직후 첫 읽기만 ENOENT를 반환한 사례가 있다.
        # 준비 표시(41)와 담당 파일(42)을 구분한다. 파일 교체나 작업 자체는 반복하지 않는다.
        read = ("export LC_ALL=C; cat /tmp/baton-jobs-ready || exit 41; echo; "
                "cat /run/baton-jobs/owner || exit 42")
        for attempt in range(4):
            require(self.read_owner() == owner, "호스트 정기 작업 담당 불일치")
            try:
                result = docker("exec", worker, "sh", "-ec", read)
                break
            except OwnerNotVisible:
                if attempt == 3:
                    raise
                print("담당 파일 일시 미확인, 같은 컨테이너에서 재조회", service, attempt + 1, file=sys.stderr)
                time.sleep(0.1 * (2 ** attempt))
        require(result.splitlines() == [service, owner] and self.read_owner() == owner,
                "정기 작업 담당 또는 앱 버전 불일치")
        return worker

    def handover(self, old, new):
        """담당 교체 중 새 작업은 양쪽 모두 막고, 기존 실행이 모두 반환한 뒤에만 재개한다."""
        owner = self.read_owner()
        require(owner in (old, new, "paused-" + old, "paused-" + new), "정기 작업 담당 불일치")
        self.check_worker(new, owner)
        if owner == new:
            return
        if owner != "paused-" + new:
            self.check_worker(old, owner)
            atomic(self.owner, "paused-" + old + "\n", 0o644)
            worker = self.check_worker(old, "paused-" + old)
            # 작업 시작 표시를 먼저 만들고 담당 파일을 읽으므로 idle 확인 뒤 진입하는 작업은 건너뛴다.
            for _ in range(60):
                signal = docker("exec", worker, "sh", "-ec",
                                'if [ -e /tmp/baton-jobs-busy ]; then echo busy; else echo idle; fi')
                if signal == "idle":
                    break
                require(signal == "busy", "정기 작업 상태를 확인하세요.")
                time.sleep(0.5)
            else:
                raise ValueError("실행 중인 정기 작업이 있어 인계를 멈췄습니다.")
        # 인계 도중 중단돼 원래 담당에게 복귀하는 경우에는 다른 쪽이 시작된 적이 없다.
        atomic(self.owner, new + "\n", 0o644)
        self.check_worker(new, new)

    def backend(self):
        """기존 backend 주소를 쓰는 프론트가 있으면 그 주소를 제거하지 않는다."""
        pair = self.ready()["active"]
        web = pair["frontend"]
        if any(entry["service"] == "frontend" for entry in (web, web.get("compat", web))):
            origin = docker("exec", self.container("frontend"), "node", "-p", "process.env.BATON_BOARD_API_ORIGIN")
            require(origin == "http://nginx:8084", "먼저 같은 SHA의 프론트를 색상 슬롯으로 이전하세요.")
        self.slots("backend", pair)

    def frontend(self):
        """기존 화면에 배포 버전이 있는지 확인한 뒤에만 이전 슬롯을 비운다."""
        web = self.ready()["active"]["frontend"]
        self.check_web(self.container(web["service"]), web["sha"])
        if "compat" in web:
            self.retire()
        self.slots("frontend", self.ready()["active"])

    def check_web(self, cid, sha):
        """ECR 태그만 바꾼 구버전 이미지를 거부한다. 실제 Next 빌드 기록을 검사한다."""
        actual = docker("exec", cid, "node", "-p",
                        'require("./.next/required-server-files.json").config.deploymentId')
        require(actual == sha, "실제 프론트 빌드와 배포 SHA가 다릅니다.")

    def slots(self, app, pair):
        """최초 서비스도 슬롯으로 센다. 이전 컨테이너가 남아 있으면 세 번째 앱을 만들지 않는다."""
        active = pair[app]["service"]
        candidate = app + ("-green" if active == app + "-blue" else "-blue")
        for service in (app, app + "-blue", app + "-green"):
            if service == active:
                continue
            existing = docker("ps", "-aq", "--filter", "label=com.docker.compose.project=" + self.project,
                              "--filter", "label=com.docker.compose.service=" + service)
            require(not existing, "이전 슬롯이 남아 있습니다. 진행 중인 요청과 정리 여부를 확인하세요.")
        print(active, candidate)

    def prepare(self):
        """원래 컨테이너와 두 SHA 이력을 확인한 뒤 프록시 교체 전에 복구 지점을 남긴다."""
        require(not self.state.exists() and not self.state.is_symlink(), "전환 상태가 이미 있습니다.")
        active, previous = {}, {}
        for app in APPS:
            path = self.home / "state" / app
            require(path.is_file() and not path.is_symlink(), "기존 이력 파일 오류")
            sha, old = path.read_text().split()
            active[app] = dict(service=app, sha=sha)
            previous[app] = None if old == "-" else dict(service=app, sha=old)
        state = dict(phase="installing", active=active, previous=previous, pending=None)
        validate(state)
        require(self.read_owner() == "backend", "기존 백엔드가 담당해야 합니다.")
        self.check_worker("backend", "backend")
        self.endpoints(active)
        self.legacy_proxy()
        self.probe()
        for directory in (self.root, self.peers.parent):
            require(not directory.is_symlink(), "잘못된 설정 디렉터리입니다.")
            directory.mkdir(exist_ok=True)
            directory.chmod(0o755)
        atomic(self.config, nginx_config(), 0o644)
        atomic(self.peers, upstreams(active), 0o644)
        self.save(state)

    def legacy_proxy(self):
        """기존 프록시 복귀 후에만 이전 방식의 배포를 다시 허용한다."""
        proxy = self.container("nginx")
        label = '{{if index .Config.Labels "kr.baton.routes"}}routed{{else}}legacy{{end}}'
        require(docker("inspect", "--format", label, proxy) == "legacy", "기존 프록시 복귀를 확인하세요.")
        docker("exec", proxy, "nginx", "-t")

    def restore(self):
        """두 앱 모두 최초 서비스에서 처리 중일 때만 프록시 원복을 준비한다."""
        state = self.read()
        require(state["phase"] not in ("switching", "draining", "detaching"), "진행 중인 전환을 먼저 복구하세요.")
        require(names(state["active"]) == "backend frontend", "기존 앱 쌍을 먼저 복구하세요.")
        for app in APPS:
            sha, _ = (self.home / "state" / app).read_text().split()
            require(sha == state["active"][app]["sha"], "기존 배포 이력이 다릅니다.")
        if state["phase"] == "ready":
            self.verify(state["active"])
        self.endpoints(state["active"])
        self.save(dict(state, phase="restoring"))

    def restored(self):
        """원복 검증에 실패하면 상태 파일을 남겨 후속 배포를 차단한다."""
        state = self.read()
        require(state["phase"] == "restoring", "원복 준비가 필요합니다.")
        self.legacy_proxy()
        self.endpoints(state["active"])
        self.probe()
        self.state.unlink()
        sync_directory(self.state.parent)

    def ready(self):
        """다음 작업 전에는 마지막 확정 상태와 실제 응답이 모두 일치해야 한다."""
        state = self.read()
        require(state["phase"] == "ready", "미완료 전환이 있습니다.")
        self.verify(state["active"])
        active = state["active"]["backend"]["service"]
        require(self.read_owner() == active, "정기 작업 담당 불일치")
        self.check_worker(active, active)
        return state

    def certificate(self):
        """인증서 갱신이 미확정 연결 설정까지 함께 적용하지 않도록 한다."""
        state = self.read()
        require(state["phase"] == "ready" and self.config.read_text() == nginx_config()
                and self.peers.read_text() == upstreams(state["active"])
                and self.live(self.container("nginx")) == names(state["active"]), "인증서 작업 전 경로 확인 필요")

    def workers(self, proxy):
        """고정 Nginx 이미지의 master 직속 worker만 읽는다. 종료 중인 세대도 포함한다."""
        rows = docker("exec", proxy, "ps", "-o", "pid,ppid,args").splitlines()
        require(any(re.match(r"\s*1\s+0\s+nginx: master process ", row) for row in rows),
                "Nginx master 확인 실패")
        workers = {}
        for row in rows:
            match = re.fullmatch(r"\s*(\d+)\s+1\s+nginx: worker process( is shutting down)?\s*", row)
            if match:
                workers[int(match[1])] = bool(match[2])
        require(workers and not all(workers.values()), "Nginx worker 확인 실패")
        return workers

    def stage(self, service, sha):
        """자동 배포에서만 두 컨테이너 ID를 고정한다. 수동 최초 이전용 슬롯은 자동 제거하지 않는다."""
        self.begin(service.split("-")[0], service, sha, managed=True)

    def snapshot(self, state):
        """전환과 복귀 각각의 reload 직전에 기존 요청을 처리할 수 있는 worker 세대를 기록한다."""
        record = state["drain"]
        proxy = self.container("nginx")
        require(proxy == record["proxy"], "전환 중 프록시가 교체됐습니다.")
        record["workers"] = sorted(self.workers(proxy))
        self.save(state)

    def wait_for_requests(self, record):
        """이전 PID와 종료 중인 모든 worker가 사라질 때까지 기다린다. 시간 초과 시 두 앱을 남긴다."""
        deadline = time.monotonic() + 60
        while True:
            current = self.workers(record["proxy"])
            if current.keys().isdisjoint(record["workers"]) and not any(current.values()):
                return
            require(time.monotonic() < deadline, "이전 요청 종료 대기 초과. 두 버전을 유지합니다.")
            time.sleep(0.5)

    def check_destination(self, state):
        """정리 중에도 활성 버전의 ID, 실제 요청 경로, HTTPS와 작업 담당이 같아야 한다."""
        record = state["drain"]
        active = state["active"]["backend"]["service"]
        require(self.container("nginx") == record["proxy"], "프록시 변경으로 정리 중단")
        self.verify(state["active"])
        worker = self.check_worker(active, active)
        app = drain_app(record)
        service = state["active"][app]["service"]
        current = worker if app == "backend" else self.container(service)
        require(current == record["slots"][service], "활성 앱 교체로 정리 중단")

    def retired_container(self, record):
        """중단·재시작 뒤에도 지정된 프로젝트와 서비스, ID 및 SHA가 일치하는 한 개만 선택한다."""
        version = record["retire"]
        service = version["service"]
        current = docker("ps", "-aq", "--no-trunc", "--filter", "label=com.docker.compose.project=" + self.project,
                         "--filter", "label=com.docker.compose.service=" + service)
        if not current:
            return None
        require(current == record["slots"][service], "정리 대상 컨테이너가 달라졌습니다.")
        image = f"{self.registry}/baton-{drain_app(record)}:" + version["sha"]
        expected = docker("image", "inspect", "--format", "{{.Id}}", image)
        actual = docker("inspect", "--format", "{{.Config.Image}} {{.Image}}", current)
        require(actual == f"{image} {expected}", "정리 대상 이미지 불일치")
        return current

    def cleanup(self):
        """확정한 활성 경로는 유지한다. 중단되면 이전 ID를 기억한 상태로 정리만 재개한다."""
        state = self.read()
        require(state["phase"] == "draining", "정리 기록이 없습니다.")
        record = state["drain"]
        self.wait_for_requests(record)
        self.check_destination(state)
        # 서비스 이름만으로 컨테이너를 지우지 않는다. 정지·삭제 사이에도 같은 객체인지 확인한다.
        retired = self.retired_container(record)
        if retired:
            # Docker의 기본 종료 제한은 초과 시 SIGKILL을 보낸다. 관측만 제한하고 강제 종료하지 않는다.
            docker("stop", "--timeout", "-1", retired, timeout=45)
            self.check_destination(state)
            require(self.retired_container(record) == retired, "종료한 앱 확인 실패")
            docker("rm", retired)
            require(self.retired_container(record) is None, "이전 앱 정리 확인 실패")
        del state["drain"]
        self.save(dict(state, phase="ready"))

    def resume(self):
        """재시작으로 PID가 재사용됐을 수 있다. 같은 프록시와 활성 경로를 확인하고 새 세대를 구분한다."""
        state = self.read()
        require(state["phase"] == "draining", "재개할 정리 기록이 없습니다.")
        self.check_destination(state)
        self.snapshot(state)
        self.reload(state["active"])
        self.cleanup()

    def retire(self):
        """직전 프론트로 향하는 요청을 먼저 끊고 기존 worker가 끝나면 해당 ID만 정리한다."""
        state = self.read()
        active = state["active"]
        web = active["frontend"]
        require(state["phase"] in ("ready", "detaching") and "compat" in web, "분리할 버전을 확인하세요.")
        old = web["compat"]
        target = active | {"frontend": dict(service=web["service"], sha=web["sha"])}
        proxy = self.container("nginx")
        # reload 뒤 저장 직전에 중단된 경우에만 분리된 설정도 허용한다.
        disk = self.peers.read_text()
        require(proxy == old["proxy"] and self.container(web["service"]) == old["current"]
                and self.config.read_text() == nginx_config() and self.live(proxy) == names(active)
                and (disk == upstreams(active) or state["phase"] == "detaching" and disk == upstreams(target)),
                "프론트 분리 전 경로 또는 ID 불일치")
        self.endpoints(target)
        backend = active["backend"]["service"]
        self.check_worker(backend, backend)
        record = dict(proxy=proxy, slots={old["service"]: old["id"], web["service"]: old["current"]},
                      workers=sorted(self.workers(proxy)), retire=dict(service=old["service"], sha=old["sha"]))
        self.retired_container(record)
        self.save(dict(state, phase="detaching"))
        self.reload(target)
        self.verify(target)
        self.save(dict(state, phase="draining", active=target, drain=record))
        self.cleanup()

    def finish(self, state, active, retired):
        """정리 전 활성 경로와 제거할 버전을 함께 저장한다. 이전 SHA 이력과 제거 대상은 다를 수 있다."""
        phase = "ready"
        if "drain" in state:
            state["drain"]["retire"] = retired
            phase = "draining"
        self.save(dict(state, phase=phase, active=active, pending=None))

    def begin(self, app, service, sha, *, managed=False):
        """후보 검사가 끝난 한 앱만 전환 대상으로 기록한다. 이때는 아직 트래픽을 바꾸지 않는다."""
        state = self.ready()
        pending = {app: dict(service=service, sha=sha)}
        change = dict(state, phase="switching", pending=pending)
        validate(change)
        current = state["active"][app]
        old = current["service"]
        if app == "backend":
            candidate = self.check_worker(service, old)
        if managed:
            proxy = self.container("nginx")
            prior = self.container(old)
            if app == "frontend":
                candidate = self.container(service)
                self.check_web(prior, current["sha"])
                self.check_web(candidate, sha)
                if current["sha"] != sha:
                    pending[app]["compat"] = dict(current, id=prior, current=candidate, proxy=proxy)
            change["drain"] = dict(proxy=proxy, workers=[], retire=None, slots={old: prior, service: candidate})
        self.endpoints(state["active"] | pending)
        self.save(change)

    def check_route_source(self, proxy, expected):
        """대기 중에 프록시가 교체되거나 호스트 파일이 달라지면 재시도와 적용을 중단한다."""
        require(self.container("nginx") == proxy, "경로 검사 중 Nginx 교체")
        require(not self.peers.is_symlink() and self.peers.is_file() and self.peers.read_bytes() == expected,
                "호스트 active.conf 누락 또는 내용 불일치")

    def reload(self, pair):
        """승인된 경로를 한 번 게시하고 같은 프록시에서 내용과 문법을 확인한 뒤 한 번만 적용한다."""
        proxy = self.container("nginx")
        config = upstreams(pair)
        expected = config.encode()
        checksum = f"{hashlib.sha256(expected).hexdigest()}  {ACTIVE_PATH}"
        atomic(self.peers, config, 0o644)
        # 호스트의 원자적 교체 직후 컨테이너에서는 같은 이름이 잠시 보이지 않을 수 있다.
        for attempt, delay in enumerate((0, *ROUTE_DELAYS)):
            if delay:
                time.sleep(delay)
            self.check_route_source(proxy, expected)
            try:
                require(docker("exec", proxy, "sha256sum", ACTIVE_PATH) == checksum,
                        "Nginx active.conf 내용 불일치")
                docker("exec", proxy, "nginx", "-t")
                break
            except RouteNotVisible as stage:
                if attempt == len(ROUTE_DELAYS):
                    raise ValueError(f"Nginx active.conf 누락 지속 ({stage}, 재확인 {attempt}회)") from None
                print(f"Nginx active.conf 미반영 ({stage}), 재확인 {attempt + 1}회", file=sys.stderr)
        self.check_route_source(proxy, expected)
        docker("exec", proxy, "nginx", "-s", "reload")

    def switch(self):
        """저장한 후보와 기존 서비스가 모두 살아 있을 때만 새 요청을 넘긴다."""
        state = self.read()
        require(state["phase"] == "switching", "준비된 전환이 없습니다.")
        self.verify(state["active"])
        target = state["active"] | state["pending"]
        self.endpoints(target)
        if "drain" in state:
            self.snapshot(state)
        self.reload(target)
        if "drain" in state:
            # reload 신호가 반환돼도 이전 worker가 잠시 응답한다. 새 경로를 확인한 뒤 API를 검사한다.
            self.verify(target)

    def confirm(self):
        """실제 응답 검사를 통과한 뒤에만 정상 이력을 이동한다. 같은 SHA는 직전 버전을 보존한다."""
        state = self.read()
        require(state["phase"] in ("installing", "switching"), "확정할 작업이 없습니다.")
        target = state["active"] | (state["pending"] or {})
        self.verify(target)
        if "drain" in state:
            record = state["drain"]
            require(record["workers"] and self.container("nginx") == record["proxy"]
                    and all(self.container(service) == cid for service, cid in record["slots"].items()),
                    "전환 중 컨테이너 변경 또는 worker 기록 누락")
        app = next(iter(state["pending"] or {"backend": None}))
        old = state["active"][app]
        if app == "backend":
            self.handover(old["service"], target[app]["service"])
        else:
            backend = target["backend"]["service"]
            self.check_worker(backend, backend)
        if old["sha"] != target[app]["sha"]:
            state["previous"][app] = old
        # 새 SHA 전환에 성공했을 때만 직전 화면용 슬롯을 유지한다.
        if "compat" in target[app]:
            del state["drain"]
        self.finish(state, target, old)

    def recover(self):
        """미확정 전환은 마지막 정상 쌍으로 복구한다. 다른 경로를 발견하면 누구도 종료하지 않는다."""
        state = self.read()
        require(state["phase"] == "switching", "미완료 앱 전환이 없습니다.")
        active = state["active"]
        target = active | state["pending"]
        live = self.live(self.container("nginx"))
        require(live in (names(active), names(target)) and self.config.read_text() == nginx_config()
                and self.peers.read_text() in (upstreams(active), upstreams(target)), "알 수 없는 연결 상태입니다.")
        self.endpoints(active)
        # 신호 직후 이전 worker가 잠시 응답할 수 있으므로 확정된 쌍을 다시 읽힌다.
        if "drain" in state:
            self.snapshot(state)
        self.reload(active)
        self.verify(active)
        app = next(iter(state["pending"]))
        if app == "backend":
            self.handover(target[app]["service"], active[app]["service"])
        else:
            backend = active["backend"]["service"]
            self.check_worker(backend, backend)
        self.finish(state, active, dict(service=target[app]["service"], sha=target[app]["sha"]))

    def status(self):
        """복구 방법을 고를 때 필요한 단계만 출력한다."""
        print(self.read()["phase"])


def main(home, project, registry, command, *args):
    """기존 9번 파일 잠금을 이어받은 내부 호출만 허용한다."""
    lock = Path(home) / "deploy.lock"
    require(not lock.is_symlink() and os.path.samestat(os.fstat(9), lock.stat()), "배포 잠금이 필요합니다.")
    fcntl.flock(9, fcntl.LOCK_EX | fcntl.LOCK_NB)
    routes = Routes(home, project, registry)
    if command == "begin" and len(args) == 3:
        routes.begin(*args)
        return
    if command == "stage" and len(args) == 2:
        routes.stage(*args)
        return
    actions = {"jobs": routes.prepare_jobs, "backend": routes.backend,
               "frontend": routes.frontend, "retire": routes.retire,
               "cleanup": routes.cleanup, "resume": routes.resume,
               "prepare": routes.prepare, "confirm": routes.confirm, "ready": routes.ready,
               "certificate": routes.certificate, "switch": routes.switch, "recover": routes.recover,
               "restore": routes.restore, "restored": routes.restored, "status": routes.status}
    require(not args and command in actions, "알 수 없는 전환 명령입니다.")
    actions[command]()


if __name__ == "__main__":
    try:
        main(*sys.argv[1:])
    except (OSError, ValueError, TypeError, KeyError, subprocess.SubprocessError) as error:
        # Docker·인증서·응답 원문은 출력하지 않는다.
        phase = sys.argv[4] if len(sys.argv) > 4 and sys.argv[4] in ("switch", "confirm", "recover") else "check"
        print("연결 상태 확인 실패", phase, error if type(error) is ValueError else type(error).__name__, file=sys.stderr)
        sys.exit(1)
