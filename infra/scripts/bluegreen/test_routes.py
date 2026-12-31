"""Nginx와 Docker를 호출하지 않고 상태 전이와 중단 시 안전 조건을 검증한다."""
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

    def test_different_and_same_sha(self):
        """재실행 시에도 마지막 다른 SHA와 다른 앱의 이력을 잃지 않는다."""
        for color in ("blue", "green"):
            self.router.begin("backend", "backend-" + color, "c"*40)
            self.router.switch()
            self.router.confirm()
            state = self.router.read()
            self.assertEqual(self.old["backend"], state["previous"]["backend"])
            self.assertEqual(self.old["frontend"], state["active"]["frontend"])
            self.assertEqual("backend-" + color, state["active"]["backend"]["service"])
            self.assertEqual("ready", state["phase"])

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
