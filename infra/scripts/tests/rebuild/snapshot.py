"""사고 시각 이전에 완료된 S3 자료만 읽는다. 원본 복원본은 네트워크에 연결하지 않는다."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
import json
import os
from pathlib import Path
import re
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "backup"))
from postgres import SEGMENT
from restore import DB, WAL, check_prefix, segments
from sandbox_db import isolated_database
from storage import PREFIX, Store


def require(condition, reason):
    """최적화 실행에서도 검증 실패가 다음 단계로 이어지지 않게 한다."""
    if not condition:
        raise RuntimeError(reason)


def inventory(store, cutoff):
    """S3 수정 시각은 초 단위다. 사고와 같은 초에 완성된 자료도 보수적으로 제외한다."""
    result = {}
    for kind in ("base", "wal"):
        reply = store.request("list-objects-v2", "--prefix", f"{PREFIX}/{kind}/")
        require(not reply.get("IsTruncated") and not reply.get("NextToken"), "partial inventory")
        for obj in reply.get("Contents", []):
            when = int(datetime.fromisoformat(obj["LastModified"].replace("Z", "+00:00")).timestamp())
            if when < cutoff:
                result[obj["Key"]] = when
    return result


def choose(objects):
    """최신 완료 목록의 클러스터에서만 복구한다. 이력 분기나 다른 클러스터는 수동 검토한다."""
    bases = [key for key in objects if key.endswith("/manifest.json")]
    require(bases, "no completed base before incident")
    prefixes = [key.removesuffix("/manifest.json") for key in bases]
    systems = {check_prefix(p, "base") for p in prefixes}
    require(len(systems) == 1, "ambiguous cluster history")
    system = systems.pop()
    latest = max(objects[p + "/manifest.json"] for p in prefixes)
    matches = [p for p in prefixes if objects[p + "/manifest.json"] == latest]
    require(len(matches) == 1, "ambiguous latest base")
    base = matches[0]
    folder = f"{PREFIX}/wal/{system}/"
    names = [key[len(folder):-3] for key in objects if key.startswith(folder)
             and re.fullmatch(r"[A-F0-9]{24}\.gz", key[len(folder):])]
    require(names and len({name[:8] for name in names}) == 1, "missing or ambiguous WAL timeline")
    return base, system, max(names)


def wal_boundary(last):
    """16 MiB 조각 256개마다 다음 4 GiB 구간으로 넘어간다."""
    number = int(last[8:16], 16) * 256 + int(last[16:], 16)
    high, low = divmod(number + 1, 256)
    return number, f"{last[:8]}{high:08X}{low:08X}"


def replay(db, store, objects, base, system, last):
    """연속된 WAL을 끝까지 재생한 후 다음 조각을 기다리는 읽기 전용 대기 서버에서 검사한다."""
    meta = json.loads(store.get(base + "/manifest.json"))
    require(meta.get("prefix") == base and meta.get("parts") and
            all(f"{base}/{i:06d}" in objects for i in range(len(meta["parts"]))), "incomplete base")
    db.execute("mkdir", "-m", "700", DB, WAL)
    store.download(base, db.command("tar", "-xzf", "-", "-C", DB))
    db.execute("pg_verifybackup", DB, timeout=3600)
    manifest = json.loads(db.execute("cat", DB + "/backup_manifest"))
    names = list(segments(manifest, system, last))
    folder = f"{PREFIX}/wal/{system}/"
    require(all(folder + name + ".gz" in objects for name in names), "gap in archived WAL")

    def fetch_wal(name):
        """해시, gzip 무결성, 압축 해제 크기를 대조한 뒤에만 재생에 사용한다."""
        content = store.get(folder + name + ".gz")
        db.execute("sh", "-ec", f'cat > {WAL}/{name}.gz && gzip -t {WAL}/{name}.gz && '
                   f'test "$(gzip -dc {WAL}/{name}.gz | wc -c)" -eq {SEGMENT}', data=content)

    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(fetch_wal, names))
    # 마지막 다음 파일을 요청했다는 표식과 실제 재생 LSN을 함께 검사한다. 승격은 금지한다.
    last_segment, next_file = wal_boundary(last)
    settings = f"""
archive_mode = off
archive_command = ''
listen_addresses = ''
unix_socket_directories = '/tmp'
primary_conninfo = ''
hot_standby = on
default_transaction_read_only = on
recovery_target_timeline = 'current'
restore_command = 'if test %f = {next_file}; then touch /tmp/waiting; exit 1; fi; test -f {WAL}/%f.gz && gzip -dc {WAL}/%f.gz > %p'
"""
    db.execute("sh", "-ec", f"cd {DB} && cat >> postgresql.auto.conf && touch standby.signal",
               data=settings.encode())
    db.execute("pg_ctl", "-D", DB, "-l", "/tmp/recovery.log", "-w", "-t", "120", "start", timeout=135)
    for _ in range(40):
        if db.execute("sh", "-c", "if test -f /tmp/waiting; then echo ready; fi").strip():
            break
        time.sleep(1)
    else:
        raise TimeoutError("last WAL not consumed")
    last_start = last_segment * SEGMENT
    require(db.sql(f"""SELECT pg_is_in_recovery() AND current_setting('transaction_read_only')='on'
        AND pg_last_wal_replay_lsn() - '0/0'::pg_lsn > {last_start}""") == "t", "replay incomplete")
    return len(names)


def export_catalog(db, path):
    """앱용 신규 DB에는 구조, Flyway 이력과 공개 지역표만 전달한다. 회원 행은 내보내지 않는다."""
    counts = db.sql("""SELECT count(*), count(*) FILTER (WHERE NOT success)
                     FROM public.flyway_schema_history""").split("|")
    require(int(counts[0]) > 0 and counts[1] == "0", "invalid Flyway history")
    regions = int(db.sql("SELECT count(*) FROM public.region WHERE level = 'SIDO'"))
    require(regions > 0, "missing regions")
    for filename, flags in [("schema", ["--schema-only", "--schema=public"]),
                            ("catalog", ["--data-only", "--table=public.flyway_schema_history",
                                         "--table=public.region"])]:
        with (path / filename).open("xb") as dest:
            dest.write(db.execute("pg_dump", "-w", "-h", db.socket, "-U", "postgres", "-Fc",
                                  "--no-acl", "--no-owner", *flags, "baton"))
    return int(counts[0])


def recover(store, cutoff, path):
    """복원본을 폐기한 뒤에도 개인정보가 없는 검증 수치만 돌려준다."""
    start = time.monotonic()
    objects = inventory(store, cutoff)
    base, system, last = choose(objects)
    with isolated_database(physical=True) as db:
        n = replay(db, store, objects, base, system, last)
        latest = db.sql("SELECT extract(epoch FROM pg_last_xact_replay_timestamp())::bigint")
        require(not latest or int(latest) <= cutoff, "replay crosses incident")
        history = export_catalog(db, path)
        return dict(seconds=round(time.monotonic() - start, 1), wal_files=n, migrations=history,
                    base_age_s=cutoff - objects[base + "/manifest.json"],
                    upload_gap_s=cutoff - objects[f"{PREFIX}/wal/{system}/{last}.gz"],
                    last_transaction_gap_s=cutoff - int(latest) if latest else None)


if __name__ == "__main__":
    if not Path("/run/baton-rebuild").is_file() or Path("/opt/baton").exists():
        raise SystemExit("isolated host required")
    os.umask(0o077)
    account, incident, scratch = sys.argv[1:]
    directory = Path(scratch)
    print(json.dumps(recover(Store(account, scratch), int(incident), directory)), flush=True)
