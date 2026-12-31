"""배포 잠금 안에서 실행 중인 백엔드와 PostgreSQL을 대조한다. DB와 컨테이너는 읽기만 한다."""
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile


MARKER = "BATON_MIGRATIONS_V1"
JAR_PREFIX = "BOOT-INF/classes/db/migration/"
SCRIPT = re.compile(r"V([0-9]{14})__[a-z0-9_]+\.sql")
SHA = re.compile(r"[0-9a-f]{40}")

# 회원·매칭 행은 읽지 않는다. 이력과 인덱스는 같은 스냅샷에서 확인한다.
# 이름이 같은 잘못된 인덱스도 거부한다. 표현식과 조건은 PostgreSQL 18의 표기를 따른다.
QUERY = """
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '5s';
SET LOCAL lock_timeout = '2s';
SET LOCAL search_path = pg_catalog;
SELECT json_build_object(
    'history', COALESCE((SELECT json_agg(json_build_array(version, script, success, type))
                         FROM public.flyway_schema_history), '[]'::json),
    'connections', current_setting('max_connections')::int
                   - current_setting('superuser_reserved_connections')::int
                   - current_setting('reserved_connections')::int
                   - (SELECT sum(numbackends) FROM pg_stat_database),
    'waiting', EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted
                       AND database = (SELECT oid FROM pg_database WHERE datname = current_database())),
    'index', EXISTS (
        SELECT 1 FROM pg_index
        WHERE indrelid = to_regclass('public.progress_event')
          AND indexrelid = to_regclass('public.operator_recommendation_request')
          AND indisunique AND indisvalid AND indisready AND indislive
          AND indnkeyatts = 2 AND pg_get_indexdef(indexrelid, 1, false) = 'actor_id'
          AND pg_get_expr(indexprs, indrelid) = $$(details ->> 'requestId'::text)$$
          AND pg_get_expr(indpred, indrelid) = $$(event_type = 'OPERATOR_RECOMMENDED'::text)$$
    )
);
ROLLBACK;
"""


def manifest(filenames):
    """버전 하나당 SQL 하나를 요구한다. 경로와 나열 순서에 무관하게 전체 파일명을 비교한다."""
    expected = {}
    for filename in filenames:
        match = SCRIPT.fullmatch(filename)
        if not match or match[1] in expected:
            raise ValueError("invalid migration name or duplicate version")
        expected[match[1]] = filename
    if not expected:
        raise ValueError("empty migration list")
    return expected


def fingerprint(expected):
    """Actions가 같은 목록을 확인할 수 있게 버전을 포함한 모든 파일명을 한 값으로 요약한다."""
    return hashlib.sha256("\n".join(sorted(expected.values())).encode()).hexdigest()


def container(project, service):
    """Compose 설정과 DB 관리자 암호를 읽지 않고 현재 실행 중인 대상 하나만 고른다."""
    result = subprocess.run([
        "docker", "ps", "-q", "--no-trunc",
        "--filter", f"label=com.docker.compose.project={project}",
        "--filter", f"label=com.docker.compose.service={service}",
    ], check=True, capture_output=True, text=True, timeout=5)
    identifier = result.stdout.strip()
    if not re.fullmatch(r"[0-9a-f]{64}", identifier):
        raise ValueError("expected one running container")
    return identifier


@contextmanager
def application_jar(backend):
    """검사할 컨테이너의 JAR만 임시 경로로 복사하고 검사 직후 삭제한다."""
    with TemporaryDirectory() as directory:
        jar = Path(directory, "baton.jar")
        subprocess.run(["docker", "cp", f"{backend}:/app/baton.jar", str(jar)],
                       capture_output=True, check=True, timeout=25)
        if jar.is_symlink() or not jar.is_file():
            raise ValueError("missing application jar")
        with ZipFile(jar) as archive:
            yield archive


def migration_paths(archive):
    """Flyway SQL의 전체 경로를 보존한다. 중복 버전이나 지원하지 않는 이름은 거부한다."""
    paths = [path for path in archive.namelist() if path.startswith(JAR_PREFIX) and path.lower().endswith(".sql")]
    expected = manifest(PurePosixPath(path).name for path in paths)
    return paths, expected


def packaged_migrations(backend):
    """기동 후 DB 및 Actions와 대조할 파일명 목록을 반환한다."""
    with application_jar(backend) as archive:
        return migration_paths(archive)[1]


def migration_hashes(archive):
    """기존 SQL 수정도 감지한다. 작업 인계 도입 전의 이미지는 실행하지 않는다."""
    if "BOOT-INF/classes/baton/batonback/platform/ScheduledWork.class" not in archive.namelist():
        raise ValueError("missing scheduler control")
    paths, _ = migration_paths(archive)
    return {path: hashlib.sha256(archive.read(path)).digest() for path in paths}


def check_capacity(backend, database, *, starting):
    """한 서버에서 두 버전을 띄우는 동안 지킬 초기 여유량이다. 운영과 같은 EC2 시험 후 조정한다."""
    for directory in ("/", os.environ["BATON_POSTGRES_DATA_DIR"]):
        usage = shutil.disk_usage(directory)
        if usage.free * 5 <= usage.total:
            raise ValueError("disk space")
    # 로컬 Docker Desktop에서도 앱이 실행되는 Linux의 가용량을 읽는다.
    memory = subprocess.run(["docker", "exec", backend, "cat", "/proc/meminfo"],
                            capture_output=True, text=True, check=True, timeout=5)
    available = re.search(r"^MemAvailable:\s+([0-9]+) kB$", memory.stdout, re.MULTILINE)
    if not available or int(available[1]) < (1792 if starting else 1024) * 1024:
        raise ValueError("memory")
    if database["waiting"] is not False or database["connections"] < (20 if starting else 10):
        raise ValueError("database capacity")


def preflight(project, service, data_project, image):
    """앱을 실행하기 전에 양쪽 SQL과 현재 DB 이력이 모두 일치하는지 확인한다."""
    if service not in ("backend", "backend-blue", "backend-green") or not re.fullmatch(
            r"[a-z0-9.-]+/baton-backend:[a-f0-9]{40}", image):
        raise ValueError("invalid backend")
    backend = container(project, service)
    database = read_database(container(data_project, "postgres"))
    check_capacity(backend, database, starting=True)
    with application_jar(backend) as archive:
        active = migration_hashes(archive)
        expected = migration_paths(archive)[1]
    if compare(expected, database)[0] != "OK":
        raise ValueError("database mismatch")
    # create만 사용한다. 후보의 Spring Boot와 Flyway는 두 JAR을 대조한 뒤에만 시작한다.
    candidate = subprocess.run(
        ["docker", "create", "--pull", "never", "--network", "none", image],
        capture_output=True, text=True, check=True, timeout=25).stdout.strip()
    if not re.fullmatch(r"[0-9a-f]{64}", candidate):
        raise ValueError("invalid container")
    try:
        with application_jar(candidate) as archive:
            if migration_hashes(archive) != active:
                raise ValueError("migration change requires compatibility review")
    finally:
        subprocess.run(["docker", "rm", "-v", candidate], capture_output=True, check=True, timeout=15)


def read_database(postgres):
    """고정된 로컬 소켓과 앱 역할로만 접속한다. 실패 시 SQL·접속 오류 원문은 전달하지 않는다."""
    result = subprocess.run([
        "docker", "exec", "-i", postgres, "psql", "-XAtqw", "-v", "ON_ERROR_STOP=1",
        "-h", "/var/run/postgresql", "-U", "baton", "-d", "baton",
    ], input=QUERY, text=True, check=True, capture_output=True, timeout=15)
    return json.loads(result.stdout)


def compare(expected, database):
    """성공한 버전·파일명 쌍을 모두 비교하고, DB에서 읽은 문자열은 숫자 버전만 반환한다."""
    history, index_ok = database["history"], database["index"]
    if not isinstance(history, list) or type(index_ok) is not bool:
        raise ValueError("invalid database response")
    applied = []
    failed = False
    for version, script, success, kind in history:
        if success is not True:
            failed = True
        elif kind == "SQL" and isinstance(version, str) and re.fullmatch(r"[0-9]{14}", version):
            applied.append((version, PurePosixPath(script).name))

    # 딕셔너리나 집합으로 바꾸면 동일한 행이 두 번 들어간 경우를 놓친다.
    result = "OK"
    if failed:
        result = "FAILED_ROW"
    elif len(history) != len(applied) or sorted(applied) != sorted(expected.items()):
        result = "MISMATCH"
    elif not index_ok:
        result = "INDEX"
    latest = max((version for version, _ in applied), default="-")
    return result, len(history), latest, "VALID" if index_ok else "INVALID"


def verify(sha, app_project, data_project, service="backend"):
    """SSM에는 지정한 형식 한 줄만 남긴다. 실패는 셸의 기존 복귀 경로로 돌려보낸다."""
    if not SHA.fullmatch(sha) or service not in ("backend", "backend-blue", "backend-green"):
        return 1
    digest = count = latest = index = "-"
    result = "IMAGE"
    try:
        backend = container(app_project, service)
        expected = packaged_migrations(backend)
        digest = fingerprint(expected)
        result = "DATABASE"
        database = read_database(container(data_project, "postgres"))
        if service != "backend":
            result = "CAPACITY"
            check_capacity(backend, database, starting=False)
            result = "DATABASE"
        result, count, latest, index = compare(expected, database)
    except subprocess.TimeoutExpired:
        result = "TIMEOUT"
    except (OSError, subprocess.CalledProcessError, BadZipFile, ValueError, KeyError, TypeError):
        # 실패 지점만 공개하고 Docker·PostgreSQL 출력은 기록하지 않는다.
        pass
    print(MARKER, sha, result, digest, count, latest, index)
    return 0 if result == "OK" else 1


if __name__ == "__main__":
    if sys.argv[1:2] == ["--preflight"]:
        try:
            preflight(*sys.argv[2:])
        except (OSError, subprocess.SubprocessError, BadZipFile, ValueError, KeyError, TypeError):
            print("후보 기동 중단. 서버 여유량·DB 잠금·정기 작업 지원과 두 이미지의 SQL 및 DB 이력을 확인하세요.", file=sys.stderr)
            sys.exit(1)
    else:
        sys.exit(verify(*sys.argv[1:]))
