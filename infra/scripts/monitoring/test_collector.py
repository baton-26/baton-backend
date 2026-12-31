"""호스트·컨테이너·AWS 경계를 모의해 감시 누락과 개인정보 유출을 확인한다."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch

import collector


class CollectorTest(unittest.TestCase):
    """운영 호스트 대신 임시 파일과 가짜 도구를 사용한다."""

    def setUp(self):
        """7-1의 성공 기록과 Compose 프로젝트 구성을 준비한다."""
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.home = Path(directory.name)
        self.now = 1797800000
        self.instance = "i-0123456789abcdef0"
        self.ids = {name: str(n) * 64 for n, name in enumerate(collector.SERVICES)}
        (self.home / "target").write_text("123456789012 vol-0123456789abcdef0")
        for name in ("base", "dump", "wal"):
            (self.home / f"{name}.ok").write_text(f"42 {self.now - 1}")
        self.stamp = self.home / "stamp"
        self.stamp.touch()
        os.utime(self.stamp, (self.now, self.now))
        settings = patch.multiple(collector, HOME=self.home, STATE=self.home,
                                  TLS_REQUIRED=self.home / "sticky", HEALTH_STAMP=self.stamp,
                                  memory_used=Mock(return_value=25), disk_used=Mock(return_value=43),
                                  run=Mock(side_effect=self.command))
        settings.start()
        self.addCleanup(settings.stop)

    def command(self, *args, **kwargs):
        """가짜 명령 출력에 비공개 원문을 섞어 숫자 집계만 남는지 확인한다."""
        if args[0] == "/usr/local/sbin/baton-data":
            return b""
        if args[0] == "curl":
            if args[-1].endswith("/"):
                return b"private homepage\n200 0.01"
            return b'{"code":"AUTH_LOGIN_REQUIRED","instance":"/api/v1/auth/me"}\n401 0.025'
        if args[0] == "systemctl":
            if args[-1].endswith(".timer"):
                return b"active\nactive\nactive\n"
            if args[-1] == "baton-wal.service":
                return b"active\n"
            return b"Result=success\nActiveState=inactive\n"
        if args[:2] == ("docker", "ps"):
            return "".join(f"{cid} baton-{collector.SERVICES[name]} {name} False\n"
                           for name, cid in self.ids.items()).encode()
        if args[:2] == ("docker", "inspect"):
            return "".join(f"{cid} healthy\n" for cid in self.ids.values()).encode()
        if args[:2] == ("docker", "logs"):
            if args[-1] == self.ids["nginx"]:
                return (b"GET 200 upstream=200 duration=0.2\nGET 502 upstream=502 duration=0.2\n"
                        b"POST 503 upstream=- duration=0.125\nsecret?email=private@example.invalid\n")
            return b"2026-12-19T22:11:33Z ERROR 1 --- private@example.invalid\nsecret\n"
        raise AssertionError("unexpected command")

    def test_summary_and_metrics(self):
        """공유되는 정보에 로그 원문, 요청 본문 또는 컨테이너 ID가 없어야 한다."""
        metrics, errors, failures = collector.collect(self.now)
        self.assertEqual([], failures)
        self.assertEqual(2, metrics["Http5xx"])
        self.assertEqual(1, errors)
        self.assertEqual(25, metrics["ApiLatencyMs"])
        self.assertEqual(1, metrics["ApiHealthy"])
        self.assertNotIn("TlsDays", metrics)
        with patch.object(collector, "aws", return_value=b"{}") as aws:
            collector.publish(self.instance, self.now, metrics, errors, failures)
        self.assertEqual(2, aws.call_count)
        for raw in ["private", "secret", "/api/", self.ids["nginx"]]:
            self.assertNotIn(raw, str(aws.call_args_list))
        self.assertIn("Baton/Production", aws.call_args.args)
        data = aws.call_args.kwargs["entries"]
        self.assertEqual(15, len(data))
        for entry in data:
            self.assertEqual([{"Name": "InstanceId", "Value": self.instance}], entry["Dimensions"])
            self.assertIsInstance(entry["Value"], (int, float))

    def test_missing_or_duplicate_services(self):
        """누락, 여러 컨테이너, 다른 프로젝트, 일회성 명령을 정상으로 판단하지 않는다."""
        self.ids.pop("redis")
        self.assertEqual(0, collector.collect(self.now)[0]["RedisHealthy"])
        rows = (f"{'a'*64} baton-app backend False\n{'b'*64} baton-app backend False\n"
                f"{'c'*64} baton-data redis True\n{'d'*64} dev-app frontend False\n")
        with patch.object(collector, "run", return_value=rows.encode()):
            self.assertEqual({}, collector.running_services())

    def test_active_slots_only(self):
        """비활성 후보와 일회용 검사는 실제 서비스·로그 수집 대상을 바꾸지 않는다."""
        rows = self.command("docker", "ps").replace(b" nginx False\n", b" nginx False v1\n")
        rows += (f"{'a'*64} baton-app backend-green False\n{'b'*64} baton-app frontend-blue False\n"
                 f"{'c'*64} baton-app backend-green True\n{'d'*64} wrong backend-green False\n").encode()
        collector.run.side_effect = [rows, b"backend-green frontend", rows, b"backend frontend-blue"]
        self.assertEqual(dict(self.ids, backend="a"*64), collector.running_services())
        self.assertEqual(dict(self.ids, frontend="b"*64), collector.running_services())

    def test_unknown_or_duplicate_active_slot(self):
        """활성 버전이 모호하면 건강한 다른 슬롯을 대신 보고하지 않는다."""
        rows = self.command("docker", "ps").replace(b" nginx False\n", b" nginx False v1\n")
        rows += (f"{'a'*64} baton-app backend-green False\n{'b'*64} baton-app backend-green False\n").encode()
        collector.run.side_effect = [rows, b"backend-green frontend", rows, b"backend-blue frontend",
                                     rows, b"unknown frontend"]
        for _ in range(2):
            active = collector.running_services()
            self.assertNotIn("backend", active)
            self.assertEqual(self.ids["frontend"], active["frontend"])
        self.assertEqual({"nginx", "postgres", "redis"}, set(collector.running_services()))

    def test_stopped_timer_and_backup_error(self):
        """최근 성공 파일이 있어도 타이머 정지·검사 실패·실패 표식을 우선한다."""
        self.assertEqual(1, collector.backup_health(self.now))
        self.assertEqual(0, collector.backup_health(self.now + 181))
        for timers, result in [(b"active inactive active", b"Result=success ActiveState=inactive"),
                               (b"active active active", b"Result=exit-code ActiveState=failed")]:
            with patch.object(collector, "run", side_effect=[timers, result]):
                self.assertEqual(0, collector.backup_health(self.now))
        (self.home / "dump.failed").touch()
        self.assertEqual(0, collector.backup_health(self.now))

    def test_expired_and_future_backup(self):
        """DB 백업과 WAL의 유효 시각을 각각 판단한다."""
        self.assertEqual(1, collector.wal_health(self.now))
        self.assertEqual(0, collector.wal_health(self.now + 120))
        self.assertEqual(0, collector.wal_health(self.now - 60))
        for kind in ("base", "dump"):
            with self.subTest(kind=kind):
                marker = self.home / f"{kind}.ok"
                marker.write_text(f"42 {self.now - 26 * 3600}")
                self.assertEqual(1, collector.backup_health(self.now))
                marker.write_text(f"42 {self.now - 26 * 3600 - 1}")
                self.assertEqual(0, collector.backup_health(self.now))
                marker.write_text(f"42 {self.now - 1}")

    def test_http_failure(self):
        """응답이 다른 서버에서 왔거나 5xx인 경우 401 숫자만 믿지 않는다."""
        for reply in [b"{}\n401 0.01", b"secret\n500 0.1", b'{"code":"wrong"}\n401 0.1']:
            with patch.object(collector, "run", return_value=reply):
                self.assertEqual(0, collector.probe(collector.API_PATH, False)[0])

    def test_tls_activation_and_downgrade(self):
        """준비 전에는 HTTP만 쓰고 HTTPS가 한 번 켜지면 이후 해제도 확인한다."""
        marker = self.home / "enable-https"
        marker.touch()
        with patch.object(collector, "tls_days", return_value=27):
            self.assertEqual(27, collector.collect(self.now)[0]["TlsDays"])
            self.assertFalse(collector.TLS_REQUIRED.exists())
            collector.collect(self.now, remember_tls=True)
        marker.unlink()
        with patch.object(collector, "tls_days", side_effect=OSError("secret")):
            values, _, failures = collector.collect(self.now)
        self.assertEqual(0, values["TlsDays"])
        self.assertEqual(["tls"], failures)
        self.assertTrue(any("::127.0.0.1:18443" in c.args for c in collector.run.call_args_list))

    def test_partial_failure_and_log_interruption(self):
        """도구 오류는 누락된 지표를 숨기지 않고 수집기 경보로 이어진다."""
        with patch.object(collector, "count_logs", side_effect=subprocess.TimeoutExpired("secret", 4)):
            values, errors, failed = collector.collect(self.now)
        self.assertNotIn("Http5xx", values)
        self.assertEqual(1, values["WebHealthy"])
        self.assertEqual(["nginx-log", "backend-log"], failed)
        with patch.object(collector, "aws", side_effect=[OSError("secret"), None]) as aws:
            collector.publish(self.instance, self.now, values, errors, failed)
        data = aws.call_args.kwargs["entries"]
        self.assertEqual(0, next(m["Value"] for m in data if m["MetricName"] == "CollectorHealthy"))
        self.assertNotIn("secret", str(aws.call_args_list))

    @unittest.skipUnless(shutil.which("aws"), "AWS CLI v2 필요")
    def test_cli_uses_stdin(self):
        """실제 CLI의 오프라인 요청 검증으로 표준 입력을 중복 소비하는 문제를 잡는다."""
        checked = []

        def validate(*args, timeout, payload):
            """--generate-cli-skeleton output은 API를 호출하지 않고 형식만 검사한다."""
            self.assertIn("ap-northeast-2", args)
            self.assertEqual("file:///dev/stdin", args[-1])
            self.assertIsInstance(json.loads(payload), list)
            result = subprocess.run([*args, "--no-sign-request", "--generate-cli-skeleton", "output"],
                                    input=payload, capture_output=True, timeout=timeout)
            self.assertEqual(0, result.returncode, result.stderr)
            checked.append(args[-2])
            return b"{}"

        with patch.object(collector, "run", side_effect=validate):
            collector.publish(self.instance, self.now, {"WebHealthy": 1}, 0, [])
        self.assertEqual(["--log-events", "--metric-data"], checked)


if __name__ == "__main__":
    unittest.main()
