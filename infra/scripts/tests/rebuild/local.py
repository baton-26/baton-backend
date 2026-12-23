"""가상 회원만 포함된 DB를 없앤 뒤 로컬 MinIO에서 복원해 두 앱을 다시 검증한다."""
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from threading import Event
import time

from snapshot import recover, require
from drill import archive_loop, local_store
from postgres import run
from sandbox_db import isolated_database, wait_ready


def seed(store, archive):
    """백업 후에만 생긴 공개 지역 행을 통해 WAL 재생 여부를 검증한다."""
    with isolated_database() as db:
        db.execute("pg_restore", "-w", "-U", "postgres", "-d", "baton", "--exit-on-error",
                   "--no-owner", "--no-acl", data=archive.read_bytes())
        require(int(db.sql("SELECT count(*) FROM account")) == 2, "test users missing")
        db.configure()
        run("docker", "restart", "-t", "45", db.container)
        wait_ready(db)
        system = db.identity()
        stop = Event()
        with ThreadPoolExecutor(max_workers=1) as pool:
            task = pool.submit(archive_loop, stop, db, store, system)
            try:
                db.backup(store, "base")
                db.sql("INSERT INTO region(id,name,level) VALUES ('9900000000','훈련','SIDO')")
                last = db.sql("SELECT pg_walfile_name(pg_current_wal_lsn())")
                db.sql("SELECT pg_switch_wal()")
                for _ in range(90):
                    if db.sql("SELECT last_archived_wal FROM pg_stat_archiver") == last:
                        return
                    time.sleep(1)
                raise TimeoutError("local WAL")
            finally:
                stop.set()
                task.result()


def main():
    """원본과 재구축 앱은 서로 다른 컨테이너·볼륨·세션으로 기동한다."""
    os.umask(0o077)
    command = ["bash", "infra/scripts/tests/check-https.sh", *sys.argv[1:]]
    with TemporaryDirectory() as path:
        env = dict(os.environ, BATON_REBUILD_DIR=path)
        subprocess.run([*command, "--rebuild-seed"], check=True, env=env)
        with local_store() as store:
            seed(store, Path(path) / "seed")
            time.sleep(2)
            print(recover(store, int(time.time()), Path(path)), flush=True)
        subprocess.run([*command, "--rebuild"], check=True, env=dict(env, BATON_EXPECT_WAL="1"))


if __name__ == "__main__":
    main()
