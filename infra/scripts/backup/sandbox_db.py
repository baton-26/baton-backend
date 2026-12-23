"""복구 대상은 항상 새로 만든 네트워크 없는 일회용 컨테이너다."""
from contextlib import contextmanager
import re
import time

from postgres import Database, IMAGE, run


@contextmanager
def temporary_container(*args):
    """이번 실행이 생성한 컨테이너의 전체 ID만 사용한다. 종료 시 익명 볼륨도 정리한다."""
    cid = run("docker", "run", "--pull=never", "--rm", "-d", *args).decode().strip()
    if not re.fullmatch("[0-9a-f]{64}", cid):
        raise RuntimeError("missing container ID")
    try:
        yield cid
    finally:
        run("docker", "rm", "-fv", cid)


def wait_ready(db):
    """임시 초기화 프로세스가 아닌 실제 PostgreSQL의 준비를 기다린다."""
    for _ in range(90):
        try:
            if (db.execute("cat", "/proc/1/comm").strip() == b"postgres"
                    and db.sql("SELECT 1") == "1"):
                return
        except RuntimeError:
            pass
        time.sleep(1)
    raise TimeoutError("PostgreSQL not ready")


@contextmanager
def isolated_database(*, physical=False):
    """호스트 경로, 외부 포트, 기존 볼륨을 받지 않는다. 물리 복원에서는 initdb도 생략한다."""
    if physical:
        options = ["--entrypoint", "sleep", IMAGE, "infinity"]
    else:
        options = ["-e", "POSTGRES_DB=baton", "-e", "POSTGRES_HOST_AUTH_METHOD=trust", IMAGE]
    with temporary_container("--network", "none", *options) as cid:
        db = Database(cid, socket="/tmp" if physical else "/var/run/postgresql")
        if not physical:
            wait_ready(db)
        yield db
