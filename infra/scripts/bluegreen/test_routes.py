"""Nginx와 Docker를 호출하지 않고 상태 전이와 중단 시 안전 조건을 검증한다."""
from contextlib import ExitStack, redirect_stderr, redirect_stdout
import hashlib
import io
import json
import tempfile
import unittest
from unittest.mock import Mock, call, patch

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
        state["active"]["frontend"]["service"] = "frontend-blue"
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

    def prepare_reload(self):
        """실제 게시·복구 코드를 사용하고 Docker의 응답과 대기만 대신한다."""
        del self.router.reload
        stack = ExitStack()
        self.addCleanup(stack.close)
        self.run = stack.enter_context(patch.object(routes.subprocess, "run"))
        self.sleep = stack.enter_context(patch.object(routes.time, "sleep"))
        self.log = stack.enter_context(redirect_stderr(io.StringIO()))
        digest = hashlib.sha256(routes.upstreams(self.old).encode()).hexdigest()
        self.match = Mock(returncode=0, stdout=f"{digest}  {routes.ACTIVE_PATH}\n".encode())
        self.ok = Mock(returncode=0, stdout=b"")
        self.absent = Mock(returncode=1, stderr=(
            b"sha256sum: can't open '/etc/nginx/baton-routes/active.conf': No such file or directory\n"))
        self.missing_include = Mock(returncode=1, stderr=(
            b'nginx: [emerg] open() "/etc/nginx/baton-routes/active.conf" failed (2: No such file or directory)'))

    def test_missing_route_rechecks_content_and_syntax_before_one_signal(self):
        """내용 대조와 문법 검사가 같은 횟수 한도를 공유하고 쓰기와 적용은 반복하지 않는다."""
        self.prepare_reload()
        self.run.side_effect = [self.absent, self.match, self.missing_include, self.absent,
                                self.match, self.ok, self.ok]
        with patch.object(routes, "atomic", wraps=routes.atomic) as publish:
            self.router.reload(self.old)
        publish.assert_called_once_with(self.router.peers, routes.upstreams(self.old), 0o644)
        self.assertEqual([call(0.1), call(0.2), call(0.4)], self.sleep.call_args_list)
        read = ["sha256sum", routes.ACTIVE_PATH]
        test = ["nginx", "-t"]
        self.assertEqual([read, read, test, read, read, test, ["nginx", "-s", "reload"]],
                         [c.args[0][3:] for c in self.run.call_args_list])
        self.assertEqual(3, self.log.getvalue().count("미반영"))

    def test_persistent_missing_route_keeps_unconfirmed_state(self):
        """마지막 검사까지 누락이면 신호 전송, 담당 인계와 정상 이력 갱신을 금지한다."""
        self.prepare_reload()
        self.router.begin("frontend", "frontend-blue", "c"*40)
        before = self.router.read()
        self.router.verify.reset_mock()
        self.router.check_worker.reset_mock()
        self.run.return_value = self.absent
        with self.assertRaisesRegex(ValueError, "누락 지속"):
            self.router.recover()
        self.assertEqual(4, self.run.call_count)
        self.assertEqual(3, self.sleep.call_count)
        self.assertEqual(before, self.router.read())
        self.router.verify.assert_not_called()
        self.router.check_worker.assert_not_called()

    def test_invalid_route_is_never_retried(self):
        """경로 외 오류, 내용 차이, 문법 오류, 시간 초과와 신호 실패는 그대로 중단한다."""
        self.prepare_reload()
        stale = hashlib.sha256(routes.upstreams(self.old).strip().encode()).hexdigest()
        other = self.missing_include.stderr.replace(b"active.conf", b"another.conf")
        for results in (
            [Mock(returncode=0, stdout=f"{stale}  {routes.ACTIVE_PATH}\n".encode())],
            [Mock(returncode=1, stderr=self.absent.stderr.replace(b"No such file or directory", b"Permission denied"))],
            [Mock(returncode=125, stderr=self.absent.stderr)],
            [routes.subprocess.TimeoutExpired("docker", 10)],
            [self.match, Mock(returncode=1, stderr=other)],
            [self.match, Mock(returncode=1, stderr=b"syntax error")],
            [self.match, self.ok, self.missing_include],
        ):
            with self.subTest(results=results):
                self.run.reset_mock()
                self.run.side_effect = results
                with self.assertRaises((ValueError, routes.subprocess.TimeoutExpired)):
                    self.router.reload(self.old)
                self.assertEqual(len(results), self.run.call_count)
                self.sleep.assert_not_called()
        self.assertEqual("", self.log.getvalue())

    def test_changed_route_or_proxy_blocks_reload(self):
        """대기 중 호스트가 바뀌거나 문법 검사 후 프록시가 교체되면 신호를 보내지 않는다."""
        self.prepare_reload()
        self.run.return_value = self.absent
        self.sleep.side_effect = lambda _: self.router.peers.write_text("unexpected")
        with self.assertRaisesRegex(ValueError, "호스트 active.conf"):
            self.router.reload(self.old)
        self.run.assert_called_once()
        self.router.container.side_effect = ["proxy", "proxy", "replacement"]
        self.run.reset_mock()
        self.run.side_effect = [self.match, self.ok]
        with self.assertRaisesRegex(ValueError, "Nginx 교체"):
            self.router.reload(self.old)
        self.assertEqual(2, self.run.call_count)

    def test_missing_host_route_is_not_recreated(self):
        """컨테이너와 달리 호스트에서 사라진 파일은 재게시하지 않는다."""
        self.prepare_reload()
        self.run.return_value = self.absent
        self.sleep.side_effect = lambda _: self.router.peers.unlink()
        with self.assertRaisesRegex(ValueError, "호스트 active.conf"):
            self.router.reload(self.old)
        self.assertFalse(self.router.peers.exists())
        self.run.assert_called_once()

    def check_read(self, responses, expected_calls):
        """가상 Docker 종료 사유를 사용한다. 한 번도 다른 컨테이너로 재시도하지 않는다."""
        with patch.object(routes.subprocess, "run", side_effect=responses) as run, \
                patch.object(routes.time, "sleep"):
            try:
                return routes.Routes.check_worker(self.router, "backend", "backend")
            finally:
                self.assertEqual(expected_calls, run.call_count)
                self.assertTrue(all(c.args[0][2] == "proxy" for c in run.call_args_list))

    def test_only_transient_owner_not_found_is_retried(self):
        """담당 파일만 잠시 보이지 않는 경우는 회복하고, 권한·준비 표시·다른 값은 즉시 차단한다."""
        absent = Mock(returncode=42, stderr=b"cat: /run/baton-jobs/owner: No such file or directory")
        good = Mock(returncode=0, stdout=b"backend\nbackend\n")
        self.assertEqual("proxy", self.check_read([absent, absent, good], 3))
        with self.assertRaises(routes.OwnerNotVisible):
            self.check_read([absent] * 4, 4)
        for failure in (Mock(returncode=42, stderr=b"Permission denied"),
                        Mock(returncode=41, stderr=b"No such file or directory"),
                        Mock(returncode=0, stdout=b"backend\nbackend-blue\n")):
            with self.assertRaises(ValueError):
                self.check_read([failure, good], 1)
        self.router.owner.write_text("backend-green\n")
        with self.assertRaises(ValueError):
            self.check_read([good], 0)

    def prepare_drain(self, *, rollback=False):
        """배포와 복구 각각에 대한 전환 직전 PID와 정리할 컨테이너 ID를 고정한다."""
        ids = {"nginx": "1"*64, "backend": "2"*64, "backend-blue": "3"*64}
        self.router.container.side_effect = ids.__getitem__
        self.router.check_worker.side_effect = lambda service, owner: ids[service]
        self.router.workers = Mock(return_value={11: False})
        self.router.stage("backend-blue", "a"*40)
        self.router.switch()
        if rollback:
            self.router.workers.return_value = {15: False}
            self.router.recover()
        else:
            with patch.object(routes, "docker", return_value="idle"):
                self.router.confirm()
        self.router.workers.return_value = {20: False}
        self.assertEqual("draining", self.router.read()["phase"])
        return ids

    def test_worker_process_snapshot(self):
        """운영과 같은 Alpine ps 출력에서 master의 worker와 종료 중인 worker를 구분한다."""
        listing = ("PID PPID COMMAND\n 1 0 nginx: master process nginx -g daemon off;\n"
                   " 11 1 nginx: worker process is shutting down\n 15 1 nginx: worker process\n 19 0 ps")
        with patch.object(routes, "docker", return_value=listing):
            self.assertEqual({11: True, 15: False}, self.router.workers("proxy"))
        with patch.object(routes, "docker", return_value="1 0 unknown"), self.assertRaises(ValueError):
            self.router.workers("proxy")

    def test_same_sha_waits_for_old_and_exiting_workers(self):
        """같은 SHA를 다시 배포해도 직전 다른 SHA 대신 방금 교체한 서비스만 정리한다."""
        ids = self.prepare_drain()
        old = ids["backend"]
        self.router.workers.side_effect = [{11: False, 20: False}, {16: True, 20: False}, {20: False}]
        self.router.retired_container = Mock(side_effect=[old, old, None])
        with patch.object(routes.time, "sleep") as sleep, patch.object(routes, "docker") as docker:
            self.router.cleanup()
        self.assertEqual(2, sleep.call_count)
        self.assertEqual([call("stop", "--timeout", "-1", old, timeout=45), call("rm", old)],
                         docker.call_args_list)
        state = self.router.read()
        self.assertEqual("b"*40, state["previous"]["backend"]["sha"])
        self.assertEqual("ready", state["phase"])
        self.assertNotIn("drain", state)

    def test_rollback_tracks_the_rejected_candidate(self):
        """복귀할 때에도 마지막 reload 직전 worker를 기억하고 후보만 제거한다."""
        ids = self.prepare_drain(rollback=True)
        record = self.router.read()["drain"]
        self.assertEqual([15], record["workers"])
        self.assertEqual("backend-blue", record["retire"]["service"])
        self.assertEqual("backend", self.router.read_owner())
        with patch.object(routes, "docker", return_value=ids["backend"]) as docker, \
                self.assertRaises(ValueError):
            self.router.cleanup()
        self.assertEqual(["ps"], [c.args[0] for c in docker.call_args_list])

    def test_timeout_blocks_deployment_and_resume_is_idempotent(self):
        """대기 초과 때는 두 앱을 유지한다. 삭제 직후 기록에서 멈추면 남은 상태 기록만 갱신한다."""
        self.prepare_drain()
        self.router.workers.return_value = {11: True, 20: False}
        with patch.object(routes.time, "monotonic", side_effect=[0, 61]), \
                patch.object(routes, "docker") as docker, self.assertRaises(ValueError):
            self.router.cleanup()
        docker.assert_not_called()
        with self.assertRaises(ValueError):
            self.router.backend()
        self.router.workers.return_value = {20: False}
        with patch.object(routes, "docker", return_value="") as docker:
            self.router.cleanup()
        self.assertEqual(["ps"], [c.args[0] for c in docker.call_args_list])
        self.assertEqual("ready", self.router.read()["phase"])

    def test_cleanup_refuses_wrong_sha_or_changed_live_backend(self):
        """경로와 ID 또는 SHA가 달라지면 중단하고 제거 권한을 다른 슬롯으로 옮기지 않는다."""
        ids = self.prepare_drain()
        with patch.object(routes, "docker", side_effect=[ids["backend"], "expected", "other"]) as docker, \
                self.assertRaises(ValueError):
            self.router.cleanup()
        self.assertEqual(["ps", "image", "inspect"], [c.args[0] for c in docker.call_args_list])
        ids["backend-blue"] = "4"*64
        with patch.object(routes, "docker") as docker, self.assertRaises(ValueError):
            self.router.cleanup()
        docker.assert_not_called()
        state = self.router.read()
        state["drain"]["retire"] = state["active"]["backend"]
        with self.assertRaises(ValueError):
            self.router.save(state)

    def test_resume_refreshes_reused_worker_ids(self):
        """프록시 재시작으로 같은 PID가 보이면 재검증 후 같은 설정을 다시 읽혀 구분한다."""
        self.prepare_drain()
        self.router.workers.side_effect = [{11: False}, {11: True, 18: False}, {18: False}]
        self.router.retired_container = Mock(return_value=None)
        with patch.object(routes.time, "sleep") as sleep:
            self.router.resume()
        sleep.assert_called_once_with(0.5)
        self.router.reload.assert_called_with(self.router.read()["active"])
        self.assertEqual("ready", self.router.read()["phase"])

    def test_unsafe_resume_keeps_both_slots(self):
        """프록시나 활성 상태가 달라지면 재개 요청으로 실제 경로를 바꿀 수 없다."""
        ids = self.prepare_drain()
        ids["nginx"] = "4"*64
        self.router.reload.reset_mock()
        with patch.object(routes, "docker") as docker, self.assertRaises(ValueError):
            self.router.resume()
        self.router.reload.assert_not_called()
        docker.assert_not_called()
        self.assertEqual("draining", self.router.read()["phase"])

    def test_changed_candidate_cannot_take_ownership(self):
        """같은 서비스 이름으로 교체된 새 ID에 정기 작업을 넘기지 않는다."""
        ids = {"nginx": "1"*64, "backend": "2"*64, "backend-blue": "3"*64}
        self.router.container.side_effect = ids.__getitem__
        self.router.check_worker.side_effect = lambda service, owner: ids[service]
        self.router.workers = Mock(return_value={11: False})
        self.router.stage("backend-blue", "c"*40)
        self.router.switch()
        ids["backend-blue"] = "4"*64
        with self.assertRaises(ValueError):
            self.router.confirm()
        self.assertEqual("switching", self.router.read()["phase"])
        self.assertEqual("backend", self.router.read_owner())

    def test_stop_timeout_does_not_force_remove(self):
        """종료가 느린 경우 강제 정리하지 않고 확정 경로와 재시도 정보를 보존한다."""
        ids = self.prepare_drain()
        self.router.retired_container = Mock(return_value=ids["backend"])
        with patch.object(routes, "docker", side_effect=routes.subprocess.TimeoutExpired("stop", 45)) as docker, \
                self.assertRaises(routes.subprocess.TimeoutExpired):
            self.router.cleanup()
        docker.assert_called_once_with("stop", "--timeout", "-1", ids["backend"], timeout=45)
        self.assertEqual("draining", self.router.read()["phase"])

    def prepare_web(self, sha="c"*40):
        """관리형 프론트 후보와 기존 앱을 실제처럼 서로 다른 ID에 연결한다."""
        ids = {"nginx": "1"*64, "frontend": "2"*64, "frontend-blue": "3"*64}
        self.router.container.side_effect = ids.__getitem__
        self.router.check_web = Mock()
        self.router.workers = Mock(return_value={11: False})
        self.router.handover = Mock()
        self.router.reload.side_effect = lambda pair: self.router.peers.write_text(routes.upstreams(pair))
        self.router.stage("frontend-blue", sha)
        self.router.switch()
        self.router.live.return_value = "backend frontend-blue"
        return ids

    def test_legacy_board_requires_conversion(self):
        """최초 백엔드 주소에 의존하는 프론트를 남긴 채 백엔드를 제거할 수 없다."""
        with patch.object(routes, "docker", return_value="undefined"), self.assertRaises(ValueError):
            self.router.backend()
        with patch.object(routes, "docker", return_value="undefined"), self.assertRaises(ValueError):
            self.router.frontend()

    def test_web_keeps_only_previous_release(self):
        """등록된 SHA만 이전 upstream을 참조하며 일반 문서와 API는 현재 앱으로 간다."""
        ids = self.prepare_web()
        self.router.confirm()
        state = self.router.read()
        self.assertEqual("ready", state["phase"])
        self.assertEqual(self.old["backend"], state["active"]["backend"])
        self.assertEqual(self.old["frontend"], state["previous"]["frontend"])
        old = state["active"]["frontend"]["compat"]
        self.assertEqual(ids["frontend"], old["id"])
        self.assertIn(f'"{old["sha"]}" prior_web;', self.router.peers.read_text())
        self.assertIn("proxy_pass http://api;", self.router.config.read_text())
        self.router.handover.assert_not_called()
        with self.assertRaises(ValueError):
            self.router.begin("frontend", "frontend-green", "e"*40)
        old["service"] = "backend"
        with self.assertRaises(ValueError):
            self.router.save(state)

    def test_same_build_skips_compatibility(self):
        """최초 동일 SHA 전환은 원래 서비스만 정리하고 직전의 다른 SHA 이력을 유지한다."""
        self.prepare_web("a"*40)
        self.router.confirm()
        state = self.router.read()
        self.assertEqual("draining", state["phase"])
        self.assertEqual(self.old["frontend"], state["drain"]["retire"])
        self.assertEqual("b"*40, state["previous"]["frontend"]["sha"])
        self.assertNotIn("prior_web", self.router.peers.read_text())
        self.router.handover.assert_not_called()

    def test_web_failure_discards_only_candidate(self):
        """잘못된 후보를 기존 서비스의 정리 대상으로 바꾸지 않는다."""
        self.prepare_web()
        self.router.recover()
        state = self.router.read()
        self.assertEqual(self.old, state["active"])
        self.assertEqual({"service": "frontend-blue", "sha": "c"*40}, state["drain"]["retire"])
        self.assertNotIn("prior_web", self.router.peers.read_text())
        self.router.handover.assert_not_called()

    def test_retire_can_resume_after_reload(self):
        """분리 직후 중단되면 같은 앱과 프록시를 확인한 후 worker 대기를 처음부터 다시 한다."""
        ids = self.prepare_web()
        self.router.confirm()
        self.router.retired_container = Mock(return_value=None)
        self.router.verify.side_effect = ValueError("interrupted")
        with self.assertRaises(ValueError):
            self.router.retire()
        self.assertEqual("detaching", self.router.read()["phase"])
        self.assertNotIn("prior_web", self.router.peers.read_text())
        self.router.verify.side_effect = None
        ids["frontend-blue"] = "4"*64
        with self.assertRaises(ValueError):
            self.router.retire()
        ids["frontend-blue"] = "3"*64
        self.router.workers.side_effect = [{13: False}, {14: False}]
        self.router.retire()
        self.assertEqual("ready", self.router.read()["phase"])
        self.assertNotIn("compat", self.router.read()["active"]["frontend"])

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
