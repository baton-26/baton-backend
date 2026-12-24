"""실제 AWS 연결 없이 배포 판단과 실행 요약을 검증한다."""
from contextlib import redirect_stdout
from datetime import datetime, timedelta, timezone
import io
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import check_release as gate


NOW = datetime(2026, 12, 24, 1, 5, tzinfo=timezone.utc)
INSTANCE = "i-0123456789abcdef0"


def sample(key, value=1, age=60):
    """시각을 고정한 한 분의 CloudWatch 응답이다."""
    return {"Id": key, "StatusCode": "Complete", "Values": [value],
            "Timestamps": [(NOW - timedelta(seconds=age)).isoformat()]}


class ReleaseCheckTest(unittest.TestCase):
    """성공으로 오인하기 쉬운 응답과 실패 시 노출 가능한 정보를 점검한다."""

    def setUp(self):
        """매번 다른 순서로 도착해도 이름으로 매핑할 수 있는 세 지표를 준비한다."""
        self.rows = [sample("wal"), sample("collector"), sample("backup")]
        self.response = {"MetricDataResults": self.rows}

    def execute(self, error=None, instance=INSTANCE):
        """CLI 호출만 대체하고 출력과 GitHub 요약이 일치하는지 대조한다."""
        with (TemporaryDirectory() as directory,
              patch.object(gate, "datetime", wraps=datetime) as clock,
              patch.object(gate.subprocess, "run", side_effect=error) as run,
              redirect_stdout(io.StringIO()) as output):
            clock.now.return_value = NOW
            run.return_value.stdout = json.dumps(self.response).encode()
            path = Path(directory) / "summary"
            with patch.dict(os.environ, BATON_INSTANCE_ID=instance, GITHUB_STEP_SUMMARY=str(path)):
                status = gate.main()
            summary = path.read_text()
            self.assertEqual(output.getvalue(), summary)
            self.assertNotIn(INSTANCE, summary)
            self.assertNotIn("private-data", summary)
            self.assertEqual(status != 0, "다시 실행" in summary)
            return status, summary, run

    def test_healthy_and_scoped_query(self):
        """서울의 지정한 서버만 조회하고 세 지표가 모두 정상일 때 통과한다."""
        status, summary, run = self.execute()
        self.assertEqual(0, status)
        self.assertEqual(3, summary.count("2026-12-24 10:04 | 정상"))
        run.assert_called_once()
        command = run.call_args.args[0]
        self.assertEqual(["aws", "cloudwatch", "get-metric-data", "--region", "ap-northeast-2"], command[:5])
        queries = json.loads(command[command.index("--metric-data-queries") + 1])
        self.assertCountEqual(["BackupHealthy", "WalHealthy", "CollectorHealthy"],
                              [q["MetricStat"]["Metric"]["MetricName"] for q in queries])
        for query in queries:
            stat = query["MetricStat"]
            self.assertEqual((60, "Minimum"), (stat["Period"], stat["Stat"]))
            self.assertEqual("Baton/Production", stat["Metric"]["Namespace"])
            self.assertEqual([{"Name": "InstanceId", "Value": INSTANCE}], stat["Metric"]["Dimensions"])

    def test_latest_failure_wins_in_any_order(self):
        """오래된 정상값이 최신 백업 실패·WAL 장애·수집 오류를 가리지 않는다."""
        for key in gate.METRICS:
            for newest_first in (False, True):
                points = [sample(key, 1, 120), sample(key, 0, 60)]
                if newest_first:
                    points.reverse()
                row = dict(sample(key), Timestamps=[p["Timestamps"][0] for p in points],
                           Values=[p["Values"][0] for p in points])
                self.response["MetricDataResults"] = [row if r["Id"] == key else r for r in self.rows]
                with self.subTest(key=key, newest_first=newest_first):
                    status, summary, _ = self.execute()
                    self.assertEqual(1, status)
                    self.assertIn(gate.METRICS[key] + " | 2026-12-24 10:04 | 비정상", summary)

    def test_only_recent_matching_observations_pass(self):
        """경계 시각과 한 지표만 뒤처지는 경우를 구분한다."""
        for ages, expected in [([180] * 3, 0), ([181] * 3, 1), ([-1] * 3, 1), ([60, 60, 120], 1)]:
            with self.subTest(ages=ages):
                self.response["MetricDataResults"] = [sample(k, age=a) for k, a in zip(gate.METRICS, ages)]
                self.assertEqual(expected, self.execute()[0])

    def test_missing_duplicate_and_partial_responses(self):
        """누락, 중복, 경고가 있는 응답은 정상 판정의 근거로 쓰지 않는다."""
        for rows in [[], self.rows[1:], self.rows + self.rows[:1], self.rows + [sample("unknown")]]:
            self.response = {"MetricDataResults": rows}
            self.assertEqual(1, self.execute()[0])
        for extra in [{"NextToken": "private-data"}, {"Messages": [{"Value": "private-data"}]}]:
            self.response = dict(MetricDataResults=self.rows, **extra)
            self.assertEqual(1, self.execute()[0])

    def test_bad_data_never_passes(self):
        """부분 응답, 빈 표본, 비정상 값이나 시각은 차단한다."""
        for invalid in [{"StatusCode": "PartialData"}, {"StatusCode": "Forbidden"},
                        {"Timestamps": [], "Values": []}, {"Timestamps": []},
                        {"Timestamps": ["private-data"]}, {"Timestamps": ["2026-12-24T01:04:00"]},
                        {"Values": [True]}, {"Values": [0.5]}, {"Values": ["1"]}]:
            with self.subTest(invalid=invalid):
                self.rows[0] = dict(sample("wal"), **invalid)
                self.assertEqual(1, self.execute()[0])

    def test_unavailable_query_does_not_expose_errors(self):
        """권한 거부, 시간 초과, CLI 누락 시 명령·응답 원문 없이 실패한다."""
        for error in (subprocess.CalledProcessError(1, "private-data", stderr=b"AccessDenied"),
                      subprocess.TimeoutExpired("private-data", 35), OSError("private-data")):
            status, summary, _ = self.execute(error)
            self.assertEqual(1, status)
            self.assertIn("조회", summary)

    def test_missing_instance_never_queries_aws(self):
        """잘못된 변수 때문에 다른 서버의 상태를 검사하지 않는다."""
        status, _, run = self.execute(instance="")
        self.assertEqual(1, status)
        run.assert_not_called()


if __name__ == "__main__":
    unittest.main()
