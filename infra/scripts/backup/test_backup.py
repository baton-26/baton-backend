"""외부 서비스에 연결하지 않고 중단 조건과 누락 감지를 확인한다."""
import hashlib
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch

from postgres import Database
from restore import check_prefix, segments
import server
from storage import Store


class BackupTest(unittest.TestCase):
    """저장 검사와 상태 감시가 실패를 정상으로 해석하지 않는지 확인한다."""

    def setUp(self):
        """상태 디렉터리를 매번 새로 만든다. API나 실제 컨테이너는 호출하지 않는다."""
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name)
        state = patch.object(server, "STATE", self.path)
        state.start()
        self.addCleanup(state.stop)
        self.db = Mock()
        self.store = Mock()

    def test_failed_upload_does_not_ack(self):
        """WAL 전송이 실패하면 PostgreSQL에 확인 파일을 쓰지 않는다."""
        db = Database("fake")
        content = b"history"
        digest = hashlib.sha256(content).hexdigest()
        db.execute = Mock(side_effect=[f"00000002.history {digest}\n".encode(), content])
        self.store.put.side_effect = RuntimeError("S3 failed")
        with self.assertRaisesRegex(RuntimeError, "S3 failed"):
            db.archive_one(self.store, "42")
        self.assertEqual(2, db.execute.call_count)

    def test_invalid_request(self):
        """경로 이탈과 내용이 바뀐 요청을 업로드하지 않는다."""
        db = Database("fake")
        for name in ("../../secret", "00000002.history"):
            db.execute = Mock(side_effect=[f"{name} {'a' * 64}\n".encode(), b"changed"])
            with self.assertRaises(ValueError):
                db.archive_one(self.store, "42")
        self.store.put.assert_not_called()

    def test_health_after_failed_backup(self):
        """백업 실패 시 직전 성공 기록이 남아 있어도 실패하고, 재성공 후에만 정상화한다."""
        for kind in ("base", "dump", "wal"):
            server.mark(kind, "42")
        self.db.backup.side_effect = RuntimeError("interrupted")
        with self.assertRaises(RuntimeError):
            server.scheduled(self.db, self.store, "42", "base")
        with self.assertRaisesRegex(RuntimeError, "last base failed"):
            server.health(self.db, "42")
        self.db.backup.side_effect = None
        self.db.backup.return_value = "local-test"
        server.scheduled(self.db, self.store, "42", "base")
        with patch("server.shutil.disk_usage", return_value=Mock(total=10**10, free=5 * 10**9)):
            server.health(self.db, "42")
        with patch("server.shutil.disk_usage", return_value=Mock(total=10**10, free=10**8)):
            with self.assertRaisesRegex(RuntimeError, "disk space"):
                server.health(self.db, "42")

    def test_stale_status(self):
        """다른 클러스터, 빠진 기록, 미래 시각, 오래된 기록을 거부한다."""
        path = self.path / "wal.ok"
        with self.assertRaises(RuntimeError):
            server.recent(path, "42", 120)
        with patch("server.time.time", return_value=1000):
            for value in ("41 1000", "42 1001", "42 879"):
                path.write_text(value)
                with self.assertRaises(RuntimeError):
                    server.recent(path, "42", 120)

    def test_restore_range(self):
        """4GiB 경계에서 건너뛰지 않고 같은 타임라인의 세그먼트를 이어 붙인다."""
        manifest = {"System-Identifier": 42, "WAL-Ranges": [{"Timeline": 1, "End-LSN": "0/FF001234"}]}
        last = "000000010000000100000000"
        self.assertEqual(list(segments(manifest, "42", last)), ["0000000100000000000000FF", last])
        for system, name in (("43", last), ("42", "000000020000000100000000"), ("42", "0" * 24)):
            with self.assertRaises(ValueError):
                list(segments(manifest, system, name))
        with self.assertRaises(ValueError):
            check_prefix("postgres/v1/base/42/../tmp", "base")

    def test_store_rejects_wrong_destination(self):
        """운영 계정과 훈련용 엔드포인트 설정을 섞을 수 없다."""
        for account, port in (("123456789012", 9000), ("drill", None), ("drill", 0)):
            with self.assertRaises(ValueError):
                Store(account, self.path, local_port=port)

    def test_unsafe_source(self):
        """계정과 디스크를 검사해도 잘못된 바인드 마운트라면 실패한다."""
        (self.path / "target").write_text("123456789012 vol-0123456789abcdef0")
        with patch.object(server, "HOME", self.path), patch("server.run", side_effect=[
                b"", b"0" * 64, b"wrong mount"]):
            with self.assertRaisesRegex(RuntimeError, "wrong image or data mount"):
                server.production()

    def test_unit_scripts_parse(self):
        """셸 문법과 운영 이미지 고정값을 실제 Compose 파일과 대조한다."""
        directory = Path(__file__).resolve().parent
        for script in directory.glob("*.sh"):
            shell = "sh" if script.name == "notify.sh" else "bash"
            subprocess.run([shell, "-n", script], check=True)
        compose = directory.parents[1] / "docker" / "compose.data.yml"
        self.assertIn("image: " + server.IMAGE, compose.read_text())


if __name__ == "__main__":
    unittest.main()
