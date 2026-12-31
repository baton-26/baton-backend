"""Nginx와 Docker를 호출하지 않고 상태 전이와 중단 시 안전 조건을 검증한다."""
from contextlib import redirect_stdout
import io
import json
import tempfile
import unittest
from unittest.mock import Mock, patch

import routes


class RouteTest(unittest.TestCase):
    """직전 정상 SHA가 있는 배포에서 한 번에 한 앱만 이동한다."""

    def setUp(self):
        """운영 파일과 격리된 정상 상태를 만든다."""
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.router = routes.Routes(root.name, "local-test", "test.invalid")
        self.router.peers.parent.mkdir(parents=True)
        self.router.prepare_jobs()
        self.router.check_worker = Mock(return_value="worker")
        self.router.config.write_text(routes.nginx_config())
        self.old = {name: dict(service=name, sha="a"*40) for name in routes.APPS}
        previous = {name: dict(service=name, sha="b"*40) for name in routes.APPS}
        self.router.peers.write_text(routes.upstreams(self.old))
        self.router.save(dict(phase="ready", active=self.old, previous=previous, pending=None))
        self.router.endpoints = Mock()
        self.router.verify = Mock()
        self.router.container = Mock(return_value="proxy")
        self.router.live = Mock(return_value="backend frontend")
        self.router.reload = Mock()

    @patch.object(routes, "docker", return_value="idle")
    def test_different_and_same_sha(self, _docker):
        """재실행 시에도 마지막 다른 SHA와 다른 앱의 이력을 잃지 않는다."""
        for color in ("blue", "green"):
            self.router.begin("backend", "backend-" + color, "c"*40)
            self.router.switch()
            self.router.confirm()
            state = self.router.read()
            self.assertEqual(self.old["backend"], state["previous"]["backend"])
            self.assertEqual(self.old["frontend"], state["active"]["frontend"])
            self.assertEqual("backend-" + color, state["active"]["backend"]["service"])
            self.assertEqual("backend-" + color, self.router.read_owner())
            self.assertEqual("ready", state["phase"])

    def test_worker_drains_before_handover(self):
        """기존 작업이 남아 있는 동안 두 앱 모두 새 실행을 시작하지 못한다."""
        self.router.begin("backend", "backend-blue", "c"*40)
        self.router.switch()
        with patch.object(routes, "docker", side_effect=["busy", "idle"]), \
                patch.object(routes.time, "sleep") as sleep:
            sleep.side_effect = lambda _: self.assertEqual("paused-backend", self.router.read_owner())
            self.router.confirm()
        sleep.assert_called_once()
        self.assertEqual("backend-blue", self.router.read_owner())

    def test_timeout_and_interrupted_commit(self):
        """대기 초과와 담당 교체 직후 중단은 모두 마지막 정상 앱으로 복귀한다."""
        self.router.begin("backend", "backend-blue", "c"*40)
        self.router.switch()
        with patch.object(routes, "docker", return_value="busy"), patch.object(routes.time, "sleep"), \
                self.assertRaises(ValueError):
            self.router.confirm()
        self.assertEqual("paused-backend", self.router.read_owner())
        self.router.recover()
        self.assertEqual("backend", self.router.read_owner())
        self.router.begin("backend", "backend-blue", "c"*40)
        self.router.switch()
        with patch.object(routes, "docker", return_value="idle"):
            with patch.object(self.router, "save", side_effect=OSError), self.assertRaises(OSError):
                self.router.confirm()
            self.assertEqual("backend-blue", self.router.read_owner())
            self.router.recover()
        self.assertEqual("backend", self.router.read_owner())
        self.assertEqual(self.old, self.router.read()["active"])

    def test_backend_blocks_a_third_container(self):
        """기존 서비스도 남은 슬롯으로 센다. 비어 있는 반대편 색만 보고 기동하지 않는다."""
        state = self.router.read()
        state["active"]["backend"]["service"] = "backend-blue"
        self.router.save(state)
        self.router.owner.write_text("backend-blue")
        with patch.object(routes, "docker", return_value="legacy"), self.assertRaises(ValueError):
            self.router.backend()
        with patch.object(routes, "docker", return_value=""), redirect_stdout(io.StringIO()) as pair:
            self.router.backend()
        self.assertEqual("backend-blue backend-green", pair.getvalue().strip())

    def test_wrong_worker_blocks_candidate(self):
        """설정이 사라지거나 담당이 다르면 새 후보를 실행하지 않는다."""
        self.router.owner.write_text("backend-green")
        with self.assertRaises(ValueError):
            self.router.backend()
        self.router.owner.unlink()
        with self.assertRaises(ValueError):
            self.router.backend()

    def test_invalid_targets_and_damaged_state(self):
        """서비스·SHA·단계·상태 형식이 맞지 않으면 설정을 만들지 않는다."""
        before = self.router.state.read_bytes()
        for target, sha in (("backend", "c"*40), ("frontend-blue", "c"*40),
                            ("backend-red", "c"*40), ("backend-blue", "main")):
            with self.assertRaises(ValueError):
                self.router.begin("backend", target, sha)
        self.assertEqual(before, self.router.state.read_bytes())
        state = json.loads(before)
        self.router.state.write_text(json.dumps(dict(state, phase="invalid")))
        with self.assertRaises(ValueError):
            self.router.recover()
        self.router.reload.assert_not_called()

    def test_lost_signal_and_failed_probe(self):
        """설정만 새 버전이거나 검사에 실패하면 미확정 상태를 유지하고 원래 쌍으로 되돌린다."""
        self.router.begin("backend", "backend-blue", "c"*40)
        self.router.switch()
        target = self.old | self.router.read()["pending"]
        self.router.peers.write_text(routes.upstreams(target))
        self.router.verify.side_effect = ValueError("unhealthy")
        with self.assertRaises(ValueError):
            self.router.confirm()
        self.assertEqual("switching", self.router.read()["phase"])
        self.assertEqual(self.old, self.router.read()["active"])
        self.router.verify.side_effect = None
        self.router.recover()
        self.router.reload.assert_called_with(self.old)
        self.assertEqual("ready", self.router.read()["phase"])

    def test_ambiguous_recovery(self):
        """디스크나 실행 중인 경로가 알 수 없는 값이면 어떤 설정도 적용하지 않는다."""
        self.router.begin("frontend", "frontend-green", "c"*40)
        self.router.live.return_value = "backend-blue frontend"
        with self.assertRaises(ValueError):
            self.router.recover()
        self.router.live.return_value = "backend frontend"
        self.router.peers.write_text("unexpected")
        with self.assertRaises(ValueError):
            self.router.recover()
        self.router.reload.assert_not_called()
        self.assertEqual("switching", self.router.read()["phase"])

    def test_wrong_upstream_address(self):
        """라우팅 표시가 같아도 실제 응답한 IP가 다른 경우 성공할 수 없다."""
        self.router.endpoints.return_value = {"backend": "10.0.0.2:8080"}
        with patch.object(routes, "docker", return_value="X-Baton-Peer: 10.0.0.3:8080"), \
                patch.object(routes.time, "sleep"), self.assertRaises(ValueError):
            routes.Routes.verify(self.router, self.old)

    def test_directory_mount_preserves_base_config(self):
        """연결 파일만 새 inode로 교체하고 HTTPS 보안 설정과 기존 마운트는 유지한다."""
        old = self.router.config.stat()
        content = routes.upstreams(self.old)
        routes.atomic(self.router.peers, content, 0o644)
        self.assertEqual(old.st_ino, self.router.config.stat().st_ino)
        self.assertEqual(content, self.router.peers.read_text())
        self.assertIn("listen 127.0.0.1:8083;", content)
        self.assertIn("location ^~ /actuator { return 404; }", self.router.config.read_text())


if __name__ == "__main__":
    unittest.main()
