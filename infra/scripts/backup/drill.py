"""로컬 전용 복구 훈련. 실행 중인 개발 DB, 실제 계정, AWS, 도메인을 인수로 받지 않는다."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import datetime
import os
import secrets
import sys
from tempfile import TemporaryDirectory
from threading import Event
import time
from unittest.mock import patch

from postgres import run
from restore import restored, UTC_FORMAT
from sandbox_db import isolated_database, temporary_container, wait_ready
from storage import PREFIX, Store

MINIO = "minio/minio@sha256:14cea493d9a34af32f524e538b8346cf79f3321eff8e708c1e2960462bd8936e"


@contextmanager
def local_store():
    """새 임시 키와 127.0.0.1의 임의 포트만 사용한다. 실제 AWS 설정은 사용하지 않는다."""
    credentials = dict(MINIO_ROOT_USER=secrets.token_hex(10), MINIO_ROOT_PASSWORD=secrets.token_hex(24))
    with patch.dict(os.environ, credentials), TemporaryDirectory() as directory, temporary_container(
            "-p", "127.0.0.1::9000", "-e", "MINIO_ROOT_USER", "-e", "MINIO_ROOT_PASSWORD",
            "-e", "MINIO_SITE_REGION=ap-northeast-2", MINIO, "server", "/data") as cid:
        host, port = run("docker", "port", cid, "9000/tcp").decode().strip().split(":")
        if host != "127.0.0.1":
            raise RuntimeError("invalid local endpoint")
        store = Store("drill", directory, local_port=int(port))
        for _ in range(15):
            try:
                store.request("create-bucket", "--create-bucket-configuration", "LocationConstraint=ap-northeast-2")
                break
            except RuntimeError:
                time.sleep(1)
        else:
            raise RuntimeError("local S3 not ready")
        yield store


def require(ok, message):
    """최적화 옵션으로 실행해도 검증이 생략되지 않게 한다."""
    if not ok:
        raise RuntimeError(message)


def archive_loop(stop, db, store, system):
    """임시 DB에서만 호스트의 WAL 전송 동작을 반복한다."""
    while not stop.is_set():
        if not db.archive_one(store, system, wait=1):
            stop.wait(0.25)


def clock(db):
    """복구 목표와 장애 시각은 같은 DB의 UTC 시계에서 얻는다."""
    return db.sql("""SELECT to_char(clock_timestamp() AT TIME ZONE 'UTC',
                                  'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')""")


def populate(db, store):
    """기본 백업 뒤에 만든 행을 지운 뒤 삭제 내용까지 포함한 마지막 WAL의 전송을 기다린다."""
    db.sql("CREATE TABLE drill(id int PRIMARY KEY)")
    db.sql("INSERT INTO drill VALUES (1)")
    dump = db.backup(store, "dump")
    base = db.backup(store, "base")
    db.sql("INSERT INTO drill VALUES (2)")
    target = clock(db)
    db.sql("DELETE FROM drill WHERE id=2")
    db.sql("INSERT INTO drill VALUES (3)")
    incident = clock(db)
    require(rows(db) == "1,3", "wrong source after deletion")
    last = db.sql("SELECT pg_walfile_name(pg_current_wal_lsn())")
    db.sql("SELECT pg_switch_wal()")
    for _ in range(90):
        if db.sql("SELECT last_archived_wal FROM pg_stat_archiver") == last:
            db.check_backlog()
            return dump, base, target, incident, last
        time.sleep(1)
    raise TimeoutError("last WAL was not archived")


def rows(db):
    """가상 데이터의 키만 비교한다."""
    return db.sql("SELECT string_agg(id::text, ',' ORDER BY id) FROM drill")


def check_restore(store, dump, base, target, incident, last):
    """이미 없앤 원본의 도움 없이 저장소에서만 복원한다. 전후 트랜잭션을 모두 대조한다."""
    started = time.monotonic()
    with restored(store, dump) as db:
        require(rows(db) == "1", "dump mismatch")
        print(f"dump OK [1] {time.monotonic() - started:.1f}s", flush=True)
    started = time.monotonic()
    with restored(store, base, target=target, last=last) as db:
        require(rows(db) == "1,2", "point in time mismatch")
        replay = db.sql("""SELECT to_char(pg_last_xact_replay_timestamp() AT TIME ZONE 'UTC',
                                          'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')""")
        require(replay <= target < incident, "unexpected replay time")
        gap = datetime.strptime(incident, UTC_FORMAT) - datetime.strptime(replay, UTC_FORMAT)
        print(f"PITR OK [1,2] {time.monotonic() - started:.1f}s, "
              f"incident-to-last-replay {gap.total_seconds():.3f}s", flush=True)
    # 마지막 파일이 실제로 없는 구간까지 요청한다. 누락을 무시한 성공은 허용하지 않는다.
    missing = f"{last[:16]}{int(last[16:], 16) + 1:08X}"
    try:
        with restored(store, base, target=target, last=missing):
            raise AssertionError("missing WAL accepted")
    except RuntimeError as error:
        require(str(error) == "S3 get-object failed", "unexpected failure during missing WAL test")
    print("missing WAL rejected", flush=True)


def check_failure(store):
    """전송 응답 소실, 내용 충돌, 생산 명령의 비정상 종료를 실제 임시 저장소에서 재현한다."""
    key = f"{PREFIX}/wal/test/retry"
    store.put(key, b"first", wal=True)
    store.put(key, b"first", wal=True)
    try:
        store.put(key, b"changed", wal=True)
        raise AssertionError("different WAL accepted")
    except ValueError:
        require(store.get(key) == b"first", "WAL overwritten")
    try:
        store.get(key, digest="A" * 44)
        raise AssertionError("corrupted digest accepted")
    except ValueError as error:
        require(str(error) == "download checksum mismatch", "wrong checksum error")

    prefix = f"{PREFIX}/dump/test/interrupted"
    try:
        store.upload(prefix, [sys.executable, "-c", "print('partial'); raise SystemExit(1)"], {})
        raise AssertionError("broken backup accepted")
    except RuntimeError:
        contents = store.request("list-objects-v2", "--prefix", prefix)["Contents"]
        require([obj["Key"] for obj in contents] == [f"{prefix}/000000"], "wrong partial objects")
    print("WAL retry, conflict, checksum and incomplete backup OK", flush=True)


def check_disabled_archive(db):
    """비활성 서버에 이미 다른 보관 명령이 있으면 덮지 않는지 확인한다."""
    db.sql("ALTER SYSTEM SET archive_command = 'false'")
    try:
        db.configure()
        raise AssertionError("existing archive command overwritten")
    except RuntimeError as error:
        require(str(error) == "check existing archive settings", "wrong configuration error")
    db.sql("ALTER SYSTEM RESET archive_command")
    print("disabled archive configuration protected", flush=True)


def main():
    """훈련용 DB와 S3 호환 저장소를 만들고 두 종류의 복원을 확인한 뒤 정리한다."""
    # 작은 가상 DB도 여러 조각의 전송과 순차 복원을 시험하게 한다.
    with local_store() as store, patch("storage.CHUNK", 1024 * 1024):
        check_failure(store)
        with isolated_database() as db:
            check_disabled_archive(db)
            db.configure()
            run("docker", "restart", "-t", "45", db.container)
            wait_ready(db)
            db.check_backlog()
            system = db.identity()
            stop = Event()
            with ThreadPoolExecutor(max_workers=1) as pool:
                task = pool.submit(archive_loop, stop, db, store, system)
                try:
                    backups = populate(db, store)
                finally:
                    stop.set()
                    task.result()
        print("source removed, starting isolated recovery", flush=True)
        store.get(f"{backups[1]}/000001")
        check_restore(store, *backups)


if __name__ == "__main__":
    main()
