"""PostgreSQL 18의 로컬 소켓과 내장 도구를 사용한다. 컨테이너에는 AWS 권한을 주지 않는다."""
from datetime import datetime, timezone
import gzip
import hashlib
from pathlib import Path
import re
import secrets
import subprocess
import time

from storage import PREFIX

# 운영 데이터 Compose와 같은 이미지다. 복구 시 임의의 태그를 실행하지 않는다.
IMAGE = "postgres:18.7-trixie@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1"
PGDATA = "/var/lib/postgresql/18/docker"
QUEUE = "/var/lib/postgresql/baton-archive"
ARCHIVE = f'sh {QUEUE}/notify.sh "%p" "%f"'
WAL_NAME = r"(?:[0-9A-F]{24}(?:\.[0-9A-F]{8}\.backup)?|[0-9A-F]{8}\.history)"
SEGMENT = 16 * 1024 * 1024


def run(*command, data=None, timeout=60):
    """호출자만 출력을 읽는다. DB 오류 원문과 백업 내용을 서비스 로그에 쓰지 않는다."""
    result = subprocess.run(command, input=data, capture_output=True, timeout=timeout)
    if result.returncode:
        raise RuntimeError(f"{command[0]} failed")
    return result.stdout


class Database:
    """지정한 컨테이너에서만 postgres 사용자로 동작한다."""

    def __init__(self, container, socket="/var/run/postgresql"):
        """원본 소켓과 복구 컨테이너 내부 전용 소켓을 구분한다."""
        self.container = container
        self.socket = socket

    def command(self, *args):
        """셸 문자열에 사용자 입력을 합치지 않고 명령 배열을 만든다."""
        return ["docker", "exec", "-i", "--user", "postgres", self.container, *args]

    def execute(self, *args, data=None, timeout=60):
        """바이너리 입출력을 보존한다. 빈 표준 입력은 바로 닫는다."""
        return run(*self.command(*args), data=data or b"", timeout=timeout)

    def sql(self, statement):
        """한 명령의 결과를 얻는다. 오류가 있으면 다음 단계로 넘어가지 않는다."""
        return self.execute("psql", "-XAtqw", "-v", "ON_ERROR_STOP=1", "-h", self.socket,
                            "-U", "postgres", "-d", "baton", "-c", statement).decode().strip()

    def identity(self):
        """지원하는 단일 주 서버인지 확인하고 다른 클러스터와 WAL 경로를 분리한다."""
        system = self.sql("""
            SELECT system_identifier FROM pg_control_system()
             WHERE NOT pg_is_in_recovery()
               AND current_setting('server_version_num')::int / 10000 = 18
               AND pg_size_bytes(current_setting('wal_segment_size')) = 16777216
               AND current_setting('data_directory') = '/var/lib/postgresql/18/docker'
        """)
        if not re.fullmatch("[0-9]{1,20}", system):
            raise RuntimeError("unsupported PostgreSQL source")
        return system

    def configure(self):
        """명시한 점검 시간에만 호출한다. 기존 외부 보관 방식이나 다른 설정을 덮지 않는다."""
        self.identity()
        # archive_mode가 꺼지면 SHOW에는 원래 명령 대신 (disabled)가 표시된다.
        configured = self.sql("SELECT DISTINCT setting FROM pg_file_settings WHERE name='archive_command'")
        timeout = self.sql("SELECT DISTINCT setting FROM pg_file_settings WHERE name='archive_timeout'")
        if (configured not in ("", ARCHIVE) or timeout not in ("", "120s", "120")
                or self.sql("SELECT setting FROM pg_file_settings WHERE name='archive_library'")
                or self.sql("SHOW archive_command") not in ("(disabled)", "", ARCHIVE)
                or self.sql("SHOW archive_library") or self.sql("SHOW archive_mode") not in ("off", "on")
                or self.sql("SHOW wal_level") == "minimal"):
            raise RuntimeError("check existing archive settings")
        hook = Path(__file__).with_name("notify.sh").read_bytes()
        # 빈 바인드 마운트의 상위 디렉터리는 root 소유일 수 있다. 기존 디렉터리는 건드리지 않는다.
        run("docker", "exec", "--user", "root", self.container, "sh", "-ec", f"""
            test ! -L {QUEUE}
            if ! test -d {QUEUE}; then
                mkdir -m 700 {QUEUE}
                chown postgres:postgres {QUEUE}
            fi
        """)
        self.execute("sh", "-ec", f"""
            umask 077
            mkdir -p {QUEUE}
            cd {QUEUE}
            cat > notify.tmp
            mv notify.tmp notify.sh
        """, data=hook)
        # 재시작은 서비스 중단을 확인한 운영자가 별도 수행한다.
        self.sql(f"ALTER SYSTEM SET archive_command = '{ARCHIVE}'")
        self.sql("ALTER SYSTEM SET archive_timeout = '120s'")
        self.sql("ALTER SYSTEM SET archive_mode = 'on'")

    def check_archive(self):
        """보관 명령이 실제 반영됐는지 확인한다. 설정 파일만 편집된 상태는 실패다."""
        if (self.sql("SHOW archive_mode") != "on" or self.sql("SHOW archive_command") != ARCHIVE
                or self.sql("SELECT setting FROM pg_settings WHERE name='archive_timeout'") != "120"):
            raise RuntimeError("WAL archiving is not active")

    def backup(self, store, kind):
        """전체 덤프 또는 자체 WAL을 포함한 기본 백업을 완료 목록과 함께 저장한다."""
        system = self.identity()
        if kind == "dump":
            args = ["pg_dump", "-w", "-U", "postgres", "-Fc", "--no-owner", "--no-acl", "baton"]
        elif kind == "base":
            self.check_archive()
            args = ["pg_basebackup", "-w", "-U", "postgres", "-Ft", "-z", "-Xfetch", "-D", "-",
                    "--checkpoint=fast", "--manifest-checksums=SHA256"]
        else:
            raise ValueError("unknown backup type")
        stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
        prefix = f"{PREFIX}/{kind}/{system}/{stamp}-{secrets.token_hex(6)}"
        store.upload(prefix, self.command(*args), {"prefix": prefix, "started": int(time.time())})
        return prefix

    def archive_one(self, store, system, *, wait=0):
        """요청한 실제 WAL의 해시와 S3 응답을 모두 확인한 후에만 PostgreSQL에 성공을 알린다."""
        request = self.execute("sh", "-ec", f"""
            cd {QUEUE}
            while ! test -s request || cmp -s request ack; do
                if [ "$1" -le 0 ]; then exit 0; fi
                sleep 1
                set -- "$(($1 - 1))"
            done
            cat request
        """, "wait-wal", str(wait))
        if not request:
            return False
        match = re.fullmatch(rf"({WAL_NAME}) ([a-f0-9]{{64}})\n", request.decode("ascii"))
        if not match:
            raise ValueError("invalid WAL request")
        name, digest = match.groups()
        data = self.execute("head", "-c", str(SEGMENT + 1), f"{PGDATA}/pg_wal/{name}")
        if (not 0 < len(data) <= SEGMENT or (len(name) == 24 and len(data) != SEGMENT)
                or hashlib.sha256(data).hexdigest() != digest):
            raise ValueError("invalid WAL data")
        compressed = gzip.compress(data, compresslevel=1, mtime=0)
        store.put(f"{PREFIX}/wal/{system}/{name}.gz", compressed, wal=True)
        self.execute("sh", "-ec", f"cd {QUEUE} && cat > ack.tmp && mv ack.tmp ack", data=request)
        return True

    def check_backlog(self):
        """조용한 DB는 정상이다. 미전송 WAL의 누적이나 해결되지 않은 실패만 감지한다."""
        self.check_archive()
        healthy = self.sql("""
            SELECT NOT EXISTS (
                SELECT 1 FROM pg_ls_archive_statusdir()
                 WHERE name LIKE '%.ready' AND modification < now() - interval '5 minutes'
            ) AND (last_failed_time IS NULL OR last_archived_time > last_failed_time)
            FROM pg_stat_archiver
        """)
        if healthy != "t":
            raise RuntimeError("WAL backlog or archive failure")
