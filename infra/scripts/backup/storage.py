"""백업 호스트에서만 AWS CLI를 실행한다. 로컬 시험은 임시 루프백 저장소에 한정한다."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from tempfile import NamedTemporaryFile
import time

PREFIX = "postgres/v1"
CHUNK = 128 * 1024 * 1024


def checksum(data):
    """S3의 전체 객체 SHA-256 형식과 비교할 값을 만든다."""
    return base64.b64encode(hashlib.sha256(data).digest()).decode("ascii")


class Store:
    """기본 백업과 덤프는 모든 조각을 전송한 뒤에만 완료 목록을 공개한다."""

    def __init__(self, account, scratch, *, local_port=None):
        """운영은 서울의 계정별 버킷만 사용하고, 훈련은 실제 인증 설정을 상속하지 않는다."""
        self.scratch = Path(scratch)
        self.env = dict(os.environ, AWS_PAGER="", AWS_RETRY_MODE="standard", AWS_MAX_ATTEMPTS="3",
                        AWS_IGNORE_CONFIGURED_ENDPOINT_URLS="true")
        self.cli = ["aws", "--region", "ap-northeast-2", "--output", "json",
                    "--cli-connect-timeout", "5", "--cli-read-timeout", "60"]
        if local_port is not None:
            if account != "drill" or not 1024 <= local_port <= 65535:
                raise ValueError("invalid drill endpoint")
            self.env = {key: value for key, value in self.env.items() if not key.startswith("AWS_")}
            self.env.update(AWS_ACCESS_KEY_ID=os.environ["MINIO_ROOT_USER"],
                            AWS_SECRET_ACCESS_KEY=os.environ["MINIO_ROOT_PASSWORD"],
                            AWS_EC2_METADATA_DISABLED="true", AWS_CONFIG_FILE=os.devnull,
                            AWS_SHARED_CREDENTIALS_FILE=os.devnull, AWS_PAGER="", NO_PROXY="127.0.0.1")
            self.cli.extend(["--endpoint-url", f"http://127.0.0.1:{local_port}"])
            self.bucket = ["--bucket", "baton-drill"]
        else:
            if not re.fullmatch("[0-9]{12}", account):
                raise ValueError("invalid account")
            self.bucket = ["--bucket", f"baton-prod-postgres-{account}-apne2",
                           "--expected-bucket-owner", account]
        self.cli.append("s3api")

    def request(self, operation, *args):
        """계정·키·응답 원문을 로그로 전달하지 않는다. 412는 동일 WAL 재시도에만 사용한다."""
        result = subprocess.run([*self.cli, operation, *self.bucket, *args], env=self.env,
                                capture_output=True, timeout=240)
        if result.returncode:
            if operation == "put-object" and (b"PreconditionFailed" in result.stderr or b"(412)" in result.stderr):
                raise FileExistsError("S3 key already exists")
            raise RuntimeError(f"S3 {operation} failed")
        return json.loads(result.stdout or b"{}")

    def put(self, key, data, *, wal=False):
        """검증된 신규 PUT만 허용한다. 응답 소실 후 재시도한 WAL은 서버 체크섬을 대조한다."""
        digest = checksum(data)
        with NamedTemporaryFile(dir=self.scratch) as part:
            part.write(data)
            part.flush()
            try:
                reply = self.request("put-object", "--key", key, "--body", part.name,
                                     "--checksum-sha256", digest, "--if-none-match", "*")
            except FileExistsError:
                if not wal:
                    raise
                reply = self.request("head-object", "--key", key, "--checksum-mode", "ENABLED")
        if reply.get("ChecksumSHA256") != digest:
            raise ValueError("S3 checksum missing or different")
        return digest

    def get(self, key, digest=None):
        """복원 조각을 쓰기 전에 S3와 완료 목록의 체크섬을 모두 검증한다."""
        with NamedTemporaryFile(dir=self.scratch) as part:
            reply = self.request("get-object", "--key", key, "--checksum-mode", "ENABLED", part.name)
            data = Path(part.name).read_bytes()
        actual = checksum(data)
        if actual != reply.get("ChecksumSHA256") or (digest is not None and actual != digest):
            raise ValueError("download checksum mismatch")
        return data

    def upload(self, prefix, command, metadata):
        """출력이 잘리거나 PostgreSQL 명령이 실패하면 manifest.json을 만들지 않는다."""
        parts = []
        with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as source:
            for number, data in enumerate(iter(lambda: source.stdout.read(CHUNK), b"")):
                parts.append(self.put(f"{prefix}/{number:06d}", data))
        if source.returncode or not parts:
            raise RuntimeError("incomplete PostgreSQL backup")
        record = dict(metadata, parts=parts, completed=int(time.time()))
        self.put(f"{prefix}/manifest.json", json.dumps(record).encode())
        return record

    def download(self, prefix, command):
        """검증한 조각을 순서대로 새 컨테이너로 보낸다. 원본의 파일 경로를 인수로 받지 않는다."""
        record = json.loads(self.get(f"{prefix}/manifest.json"))
        if record.get("prefix") != prefix or not record.get("parts"):
            raise ValueError("wrong backup manifest")
        with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL) as dest:
            for number, digest in enumerate(record["parts"]):
                if not isinstance(digest, str) or len(digest) != 44:
                    raise ValueError("invalid manifest checksum")
                dest.stdin.write(self.get(f"{prefix}/{number:06d}", digest))
        if dest.returncode:
            raise RuntimeError("incomplete extraction")
        return record
