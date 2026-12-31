"""AWS에 연결하지 않고 이미지 출처, 전달 파일과 배포 중단 판정을 검사한다."""
import base64
import hashlib
import io
import json
import tarfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import exercise
import results
import sample


class DeliveryTest(unittest.TestCase):
    """운영 이름이나 다른 회차의 입력이 실행에 섞이는 것을 차단한다."""

    def test_repository(self):
        """계정, 리전, 실행 번호가 모두 일치해야 한다."""
        prefix = "123456789012.dkr.ecr.ap-northeast-2.amazonaws.com/"
        repo = prefix + "baton-load-aabbccdd"
        self.assertEqual(exercise.repository("123456789012", "aabbccdd", repo), repo)
        for bad in (prefix + "baton-backend", prefix + "baton-load-aabbccde", repo + ":latest",
                    repo.replace("123456789012", "111111111111"), repo.replace("-2.", "-1.")):
            with self.assertRaises(RuntimeError):
                exercise.repository("123456789012", "aabbccdd", bad)

    def test_digest(self):
        """운영자가 골랐던 커밋과 다이제스트를 고정하고 응답이 다르면 거절한다."""
        repo = "123456789012.dkr.ecr.ap-northeast-2.amazonaws.com/baton-load-aabbccdd"
        sha, digest = "a" * 40, "sha256:" + "b" * 64
        detail = dict(imageTags=["frontend-" + sha], repositoryName="baton-load-aabbccdd",
                      registryId="123456789012", imageDigest=digest)
        with patch.object(exercise, "aws", return_value=dict(imageDetails=[detail])):
            self.assertEqual(exercise.resolve_image(repo, "frontend", sha), sha + "@" + digest)
            with self.assertRaises(RuntimeError):
                exercise.resolve_image(repo, "backend", sha)
            detail["imageDigest"] = "latest"
            with self.assertRaises(RuntimeError):
                exercise.resolve_image(repo, "frontend", sha)

    def test_invalid_options_before_aws(self):
        """공개 브라우저 경로 혼용, 동일 버전과 운영 식별자는 AWS 연결 전에 거절한다."""
        opts = dict(run="aabbccdd", backend="b" * 40, frontend="f" * 40, compare="backend",
                    candidate="a" * 40, browser=False)
        with patch.object(exercise, "targets") as targets:
            for changes in (dict(run="prod"), dict(candidate="b" * 40), dict(browser=True), dict(candidate=None)):
                with self.assertRaises(RuntimeError):
                    exercise.exercise(SimpleNamespace(**dict(opts, **changes)))
            targets.assert_not_called()

    def test_delivery(self):
        """실제 분할 명령을 순서대로 재조립하고 체크섬과 역할별 필수 파일을 확인한다."""
        for role in exercise.IPS:
            batches = exercise.upload(role, True)
            self.assertTrue(all(len(json.dumps(batch)) < 48000 for batch in batches))
            text = "".join(line.split()[1] for batch in batches for line in batch if line.endswith(" >> pack.b64"))
            data = base64.b64decode(text, validate=True)
            self.assertIn(hashlib.sha256(data).hexdigest(), batches[-1][-2])
            with tarfile.open(fileobj=io.BytesIO(data)) as tar:
                names = tar.getnames()
                self.assertTrue(all(item.isfile() for item in tar))
            self.assertFalse(any(".env" in n or ".tf" in n or ".pem" in n or "browser.py" in n for n in names))
            if role == "target":
                self.assertEqual(sum(n.startswith("baseline/") for n in names), 3)
                for path in ("bluegreen/routes.py", "tests/bluegreen.sh", "tests/load/deployment.sh"):
                    self.assertIn("infra/scripts/" + path, names)
            else:
                self.assertTrue(all(n.startswith(exercise.LOAD + "/") for n in names))
                for path in ("compare.js", "measure.sh", "members.js", "results.py"):
                    self.assertIn(exercise.LOAD + "/" + path, names)


class ObservationTest(unittest.TestCase):
    """연속 실패 시간을 합산하되 누락된 관측 구간을 무중단으로 간주하지 않는다."""

    def setUp(self):
        """홈과 내 정보 API의 정상 표본을 10초 분량 준비한다."""
        self.rows = [[10000 + 250 * i, "probe", "me", 200, "ok", 10] for i in range(40)]
        self.home = [[t, group, "home", *data] for t, group, _, *data in self.rows]
        self.browse = [[t, "browse", page, *data] for t, _, page, *data in self.rows + self.home]
        self.deployment = dict(method="legacy", environment="local", service="backend", outcome="deploy",
                               images=["a", "b", "c"], startMs=12500, endMs=17200)

    def test_sampling(self):
        """동일 구간 두 호스트를 분리하고 대상의 DB 연결 누락도 거부한다."""
        host = [(i, 50, 45, 512) for i in range(0, 120, 2)]
        db = [(*row, row[0] // 2) for row in host]
        self.assertEqual(sample.compare_window(db, 10, 40, True)["dbConnectionsMax"], 20)
        self.assertNotIn("dbConnectionsMax", sample.compare_window(host, 10, 40, False))
        for rows in (host, db[:9] + db[12:], db[10:]):
            with self.assertRaises(ValueError):
                sample.compare_window(rows, 10, 40, True)

    def test_two_rounds(self):
        """가상 SSM 응답으로 각 회차의 시작, 표본 수집, 정리와 최종 비교 순서를 검사한다."""
        opts = SimpleNamespace(outcome="deploy", compare="backend", members=2, reverse=False)
        stats = results.summarize(self.rows + self.home + self.browse, 10, 2, 0)
        responses = []
        for method in ("legacy", "bluegreen", "bluegreen", "legacy"):
            responses += ["", json.dumps(dict(self.deployment, method=method)), json.dumps(stats),
                          '{"samples":60}', '{"samples":61}', "정리"]
        with patch.object(exercise, "start_site", return_value="ca") as start, \
                patch.object(exercise, "invoke", side_effect=responses) as invoke, patch("builtins.print") as output:
            for number in (1, 2):
                exercise.compare_pair(opts, dict(target="target", runner="runner"), number)
            self.assertEqual([c.args[1] for c in start.call_args_list],
                             ["legacy-1", "bluegreen-1", "bluegreen-2", "legacy-2"])
            self.assertEqual([c.args[1] for c in invoke.call_args_list],
                             ["observe", "switch", "collect", "window", "window", "finish"] * 4)
            self.assertTrue(json.loads(output.call_args.args[0])["clean"])

    def test_pair_finishes_after_error(self):
        """관측 실패 시 회차를 무효 처리하고, 후속 교체 없이 첫 대상 정리를 요청한다."""
        opts = SimpleNamespace(outcome="deploy", compare="backend", members=10, reverse=True)
        with patch.object(exercise, "start_site", return_value="ca") as start, \
                patch.object(exercise, "invoke", side_effect=[RuntimeError("표본 누락"), "정리"]) as invoke, \
                patch("builtins.print"):
            with self.assertRaisesRegex(RuntimeError, "표본 누락"):
                exercise.compare_pair(opts, dict(target="target", runner="runner"), 1)
            start.assert_called_once_with("target", "bluegreen-1", "backend", "deploy", "10")
            self.assertEqual(invoke.call_args.args, ("target", "finish"))

    def test_multiple_failures(self):
        """502를 전체 5xx에 포함한다. 완료 순서에 영향받지 않으며 성공한 응답만으로 p95를 낸다."""
        for index, status, kind in ((10, 502, "http"), (11, 503, "http"), (17, 0, "timeout"),
                                    (19, 0, "connection"), (20, 401, "session"), (21, 200, "content")):
            self.rows[index][3:] = [status, kind, 5000]
        data = results.probes(self.rows[::-1], 10)
        self.assertEqual((data["incidents"], data["observedMs"], data["longestMs"]), (3, 1500, 750))
        self.assertEqual((data["http502"], data["http5xx"], data["failed"], data["p95Ms"]), (1, 2, 6, 10))
        self.assertEqual(data["rates"]["failed"], 0.15)
        self.assertEqual([data[key] for key in ("timeout", "connection", "session", "content")], [1] * 4)

    def test_partial_run(self):
        """복구 관측과 부하 발생기가 불완전하면 결과를 버린다."""
        with self.assertRaises(ValueError):
            results.summarize(self.rows + self.home + self.browse, 10, 2, 1)
        with self.assertRaises(ValueError):
            results.probes(self.rows[:5] + self.rows[9:], 10)
        self.rows[-1][3:] = [502, "http", 1]
        with self.assertRaises(ValueError):
            results.probes(self.rows, 10)

    def test_coverage_and_pair(self):
        """측정 밖의 배포와 다른 실험 조합을 거부하고 분모가 0이면 개선율은 비운다."""
        stats = results.summarize(self.rows + self.home + self.browse, 10, 2, 0)
        with self.assertRaises(ValueError):
            results.checked_result(stats, dict(self.deployment, endMs=17999))
        before = results.checked_result(stats, self.deployment)
        after = dict(before, method="bluegreen")
        self.assertTrue(after["clean"])
        self.assertIsNone(results.compare(before, after)["metrics"]["failed"]["reductionPct"])
        for key in ("images", "members", "seconds", "service", "environment", "outcome", "intervalMs"):
            with self.assertRaises(ValueError):
                results.compare(before, dict(after, **{key: None}))
