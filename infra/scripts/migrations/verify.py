"""배포 잠금 안에서 실행 중인 백엔드와 PostgreSQL을 대조한다. DB와 컨테이너는 읽기만 한다."""
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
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


def packaged_migrations(backend):
    """검증한 이미지의 읽기 전용 JAR에서 파일명만 읽는다. 내부 파일은 압축 해제하지 않는다."""
    with TemporaryDirectory() as directory:
        jar = Path(directory, "baton.jar")
        subprocess.run(["docker", "cp", f"{backend}:/app/baton.jar", str(jar)],
                       capture_output=True, check=True, timeout=25)
        if jar.is_symlink() or not jar.is_file():
            raise ValueError("missing application jar")
        with ZipFile(jar) as archive:
            return manifest(PurePosixPath(path).name for path in archive.namelist()
                            if path.startswith(JAR_PREFIX) and path.lower().endswith(".sql"))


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


def verify(sha, app_project, data_project):
    """SSM에는 지정한 형식 한 줄만 남긴다. 실패는 셸의 기존 복귀 경로로 돌려보낸다."""
    if not SHA.fullmatch(sha):
        return 1
    digest = count = latest = index = "-"
    result = "IMAGE"
    try:
        expected = packaged_migrations(container(app_project, "backend"))
        digest = fingerprint(expected)
        result = "DATABASE"
        database = read_database(container(data_project, "postgres"))
        result, count, latest, index = compare(expected, database)
    except subprocess.TimeoutExpired:
        result = "TIMEOUT"
    except (OSError, subprocess.CalledProcessError, BadZipFile, ValueError, KeyError, TypeError):
        # 실패 지점만 공개하고 Docker·PostgreSQL 출력은 기록하지 않는다.
        pass
    print(MARKER, sha, result, digest, count, latest, index)
    return 0 if result == "OK" else 1


if __name__ == "__main__":
    sys.exit(verify(*sys.argv[1:]))
