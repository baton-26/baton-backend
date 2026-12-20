"""EC2의 관리자가 설치한 systemd 전용 진입점. 운영 DB 복원과 재시작은 제공하지 않는다."""
import argparse
from contextlib import contextmanager
import fcntl
import os
from pathlib import Path
import re
import shutil
import sys
from tempfile import TemporaryDirectory
import time

from postgres import Database, IMAGE, run
from storage import Store

HOME = Path("/opt/baton")
STATE = HOME / "state" / "backup"


@contextmanager
def lock(path, *, wait=False):
    """재부팅 때 밀린 백업만 순서대로 기다린다. 설치나 중복 WAL 전송은 즉시 중단한다."""
    with path.open("a") as handle:
        fcntl.flock(handle, fcntl.LOCK_EX if wait else fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield


def production():
    """지정된 EBS, 프로젝트, 실제 마운트, 이미지까지 일치하는 서버 한 대만 허용한다."""
    account, volume = (HOME / "target").read_text().split()
    if not re.fullmatch("[0-9]{12}", account) or not re.fullmatch("vol-[a-f0-9]{17}", volume):
        raise ValueError("invalid target")
    run("/usr/local/sbin/baton-data", "check", volume)
    cid = run("docker", "ps", "--no-trunc", "--quiet", "--filter", "label=com.docker.compose.project=baton-data",
              "--filter", "label=com.docker.compose.service=postgres").decode().strip()
    if not re.fullmatch("[a-f0-9]{64}", cid):
        raise RuntimeError("expected one running server")
    template = ('{{.Config.Image}} {{range .Mounts}}{{if eq .Destination "/var/lib/postgresql"}}'
                '{{.Type}} {{.Source}} {{.RW}}{{end}}{{end}}')
    if run("docker", "inspect", "-f", template, cid).decode().strip() != f"{IMAGE} bind /data/postgres true":
        raise RuntimeError("wrong image or data mount")
    return account, Database(cid)


def mark(kind, system):
    """완료 시각과 원본 식별자를 원자적으로 교체한다. 덤프와 비밀값은 저장하지 않는다."""
    temp = STATE / f"{kind}.tmp"
    temp.write_text(f"{system} {int(time.time())}\n")
    temp.replace(STATE / f"{kind}.ok")


def recent(path, system, limit):
    """다른 원본의 상태 파일, 미래 시각, 허용 기간을 넘긴 성공 기록을 거절한다."""
    if path.is_file():
        recorded, timestamp = path.read_text().split()
        if recorded == system and 0 <= time.time() - int(timestamp) <= limit:
            return
    raise RuntimeError(f"missing or expired {path.name}")


def health(db, system):
    """타이머 중단·전송 지연·디스크 부족을 감지한다. 이상 시 systemd가 실패 상태를 남긴다."""
    db.check_backlog()
    for kind in ("base", "dump"):
        recent(STATE / f"{kind}.ok", system, 26 * 3600)
        if (STATE / f"{kind}.failed").exists():
            raise RuntimeError(f"last {kind} failed")
    recent(STATE / "wal.ok", system, 120)
    for directory in ("/data", STATE):
        usage = shutil.disk_usage(directory)
        if usage.free < max(usage.total // 5, 1024 ** 3):
            raise RuntimeError("insufficient disk space")


def scheduled(db, store, system, kind):
    """실패한 실행은 다음 성공 때까지 남긴다. 저장소의 완료 목록을 올린 뒤에만 성공이다."""
    failure = STATE / f"{kind}.failed"
    try:
        with lock(STATE / "snapshot.lock", wait=True):
            prefix = db.backup(store, kind)
            mark(kind, system)
            failure.unlink(missing_ok=True)
            print(f"{kind} complete {prefix}", flush=True)
    except Exception:
        failure.touch()
        raise


def serve_wal(db, store, system):
    """영속적인 보관 요청을 기다린다. 오류가 나면 응답하지 않고 systemd에 재시작을 맡긴다."""
    db.check_archive()
    with lock(STATE / "wal.lock"):
        mark("wal", system)
        while True:
            db.archive_one(store, system, wait=15)
            mark("wal", system)


def main():
    """설정은 운영자 명령으로만 수행한다. 서비스는 임시 경로를 실행마다 분리한다."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("job", choices=["configure", "base", "dump", "wal", "health"])
    job = parser.parse_args().job
    os.umask(0o077)
    account, db = production()
    system = db.identity()
    if job == "configure":
        with lock(HOME / "deploy.lock"), lock(STATE / "snapshot.lock"):
            db.configure()
    elif job == "health":
        run("systemctl", "is-active", "--quiet", "baton-wal.service")
        health(db, system)
    else:
        with TemporaryDirectory(dir=STATE) as scratch:
            store = Store(account, scratch)
            if job == "wal":
                serve_wal(db, store, system)
            else:
                scheduled(db, store, system, job)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        # 외부 명령의 출력·인수에는 개인정보나 연결 정보가 포함될 수 있다.
        reason = str(error) if type(error) is RuntimeError else type(error).__name__
        print(f"backup failed ({reason})", file=sys.stderr)
        sys.exit(1)
