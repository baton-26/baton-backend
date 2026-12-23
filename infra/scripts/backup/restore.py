"""운영 원본에 연결하지 않고 새 컨테이너에서만 덤프 복원과 시점 복구를 수행한다."""
import argparse
from contextlib import contextmanager
from datetime import datetime
import json
import re
from tempfile import TemporaryDirectory
import time

from postgres import SEGMENT
from sandbox_db import isolated_database
from storage import PREFIX, Store

DB = "/tmp/restore"
WAL = "/tmp/archive"
UTC_FORMAT = "%Y-%m-%dT%H:%M:%S.%fZ"


def check_prefix(prefix, kind):
    """정해진 형식의 백업 경로만 허용하고 경로에서 클러스터 번호를 얻는다."""
    match = re.fullmatch(rf"{PREFIX}/{kind}/([0-9]{{1,20}})/[0-9]{{8}}T[0-9]{{6}}Z-[0-9a-f]{{12}}", prefix)
    if not match:
        raise ValueError("invalid backup prefix")
    return match[1]


def segments(manifest, system, last):
    """기본 백업의 종료 지점부터 지정한 WAL까지 같은 타임라인의 모든 세그먼트를 요구한다."""
    if (str(manifest["System-Identifier"]) != system
            or not re.fullmatch("[0-9A-F]{24}", last) or len(manifest["WAL-Ranges"]) != 1):
        raise ValueError("wrong cluster or WAL range")
    span = manifest["WAL-Ranges"][0]
    high, low = span["End-LSN"].split("/")
    start = ((int(high, 16) << 32) + int(low, 16)) // SEGMENT
    end = int(last[8:16], 16) * 256 + int(last[16:], 16)
    if (int(last[:8], 16) != span["Timeline"] or int(last[16:], 16) >= 256 or end < start):
        raise ValueError("wrong WAL timeline or end")
    for number in range(start, end + 1):
        yield f"{last[:8]}{number // 256:08X}{number % 256:08X}"


def recover(db, store, prefix, target, last):
    """해시·물리 백업·모든 WAL을 검증한 뒤 UTC 목표 시각에서 일시 정지한 경우만 성공시킨다."""
    system = check_prefix(prefix, "base")
    timestamp = datetime.strptime(target, UTC_FORMAT).strftime("%Y-%m-%d %H:%M:%S.%f+00")
    db.execute("mkdir", "-m", "700", DB, WAL)
    store.download(prefix, db.command("tar", "-xzf", "-", "-C", DB))
    db.execute("pg_verifybackup", DB, timeout=3600)
    manifest = json.loads(db.execute("cat", f"{DB}/backup_manifest"))
    for name in segments(manifest, system, last):
        data = store.get(f"{PREFIX}/wal/{system}/{name}.gz")
        db.execute("sh", "-ec", f"cat > {WAL}/{name}.gz && gzip -t {WAL}/{name}.gz", data=data)

    # 중간의 누락이나 목표 미도달을 자동 승격으로 숨기지 않는다. 앱과 메일은 연결하지 않는다.
    settings = f"""
archive_mode = off
archive_command = ''
listen_addresses = ''
unix_socket_directories = '/tmp'
primary_conninfo = ''
hot_standby = on
default_transaction_read_only = on
restore_command = 'test -f {WAL}/%f.gz && gzip -dc {WAL}/%f.gz > %p'
recovery_target_time = '{timestamp}'
recovery_target_timeline = 'current'
recovery_target_action = 'pause'
"""
    db.execute("sh", "-ec", f"cd {DB} && cat >> postgresql.auto.conf && touch recovery.signal",
               data=settings.encode())
    db.execute("pg_ctl", "-D", DB, "-l", "/tmp/recovery.log", "-w", "-t", "600", "start", timeout=630)
    deadline = time.monotonic() + 3600
    while time.monotonic() < deadline:
        if db.sql("SELECT pg_is_in_recovery() AND pg_get_wal_replay_pause_state()='paused'") == "t":
            return
        time.sleep(1)
    raise TimeoutError("recovery target not reached")


@contextmanager
def restored(store, prefix, *, target=None, last=None):
    """커스텀 덤프는 빈 DB에만, 물리 백업은 초기화하지 않은 별도 디렉터리에만 복원한다."""
    if (target is None) != (last is None):
        raise ValueError("both target and last WAL are required")
    with isolated_database(physical=target is not None) as db:
        if target is not None:
            recover(db, store, prefix, target, last)
        else:
            check_prefix(prefix, "dump")
            store.download(prefix, db.command("pg_restore", "--exit-on-error", "--no-owner", "--no-acl",
                                              "-w", "-U", "postgres", "-d", "baton"))
            db.sql("ALTER DATABASE baton SET default_transaction_read_only = on")
        if db.sql("SHOW transaction_read_only") != "on":
            raise RuntimeError("recovered database is not read-only")
        yield db


def main():
    """승인된 격리 호스트에서만 수동 실행한다. 대화형 점검을 마치면 임시 복원본을 없앤다."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("account")
    parser.add_argument("prefix")
    parser.add_argument("--target")
    parser.add_argument("--last")
    args = parser.parse_args()
    started = time.monotonic()
    with TemporaryDirectory() as scratch:
        store = Store(args.account, scratch)
        with restored(store, args.prefix, target=args.target, last=args.last) as db:
            print(f"격리 복원 성공 ({time.monotonic() - started:.1f}초)")
            if args.target:
                print("마지막 재생 시각", db.sql("SELECT pg_last_xact_replay_timestamp()"))
            print(f"docker exec -it -u postgres {db.container} psql -X -h {db.socket} -U postgres -d baton")
            input("다른 터미널에서 검증한 뒤 Enter를 누르면 이 복원본을 정리합니다. ")


if __name__ == "__main__":
    main()
