"""자격 증명이나 외부 호출 없이 검증기의 판정과 Actions 출력을 검사한다."""
from contextlib import redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile

import report
import verify


SHA = "a" * 40
NAMES = ["V20261229101000__first.sql", "V20261229101100__middle.sql", "V20261229101200__last.sql"]
EXPECTED = verify.manifest(NAMES)
DIGEST = verify.fingerprint(EXPECTED)
MARK = f"{verify.MARKER} {SHA} OK {DIGEST} 3 {max(EXPECTED)} VALID"
PRIVATE = "RAW_OUTPUT_MUST_NOT_LEAK"


class MigrationTest(unittest.TestCase):
    """버전과 건수가 같아 보이는 잘못된 DB 이력도 구분한다."""

    def setUp(self):
        """Flyway는 하위 디렉터리를 포함한 이름을 저장할 수도 있다."""
        self.rows = [[v, "matching/" + name, True, "SQL"] for v, name in EXPECTED.items()]
        self.database = {"history": self.rows, "index": True}

    @patch.dict(os.environ, BATON_POSTGRES_DATA_DIR="/local-test")
    @patch.object(verify.shutil, "disk_usage")
    @patch.object(verify.subprocess, "run")
    def test_candidate_capacity(self, run, disk):
        """기동 전과 기동 후에 허용하는 한계값, 연결 부족과 잠금 대기를 검사한다."""
        disk.return_value = Mock(total=100, free=21)
        run.return_value.stdout = "MemAvailable: 1835008 kB\n"
        database = dict(connections=20, waiting=False)
        verify.check_capacity("app", database, starting=True)
        for invalid in [dict(connections=19), dict(waiting=True)]:
            with self.assertRaises(ValueError):
                verify.check_capacity("app", database | invalid, starting=True)
        run.return_value.stdout = "MemAvailable: 1048576 kB\n"
        with self.assertRaises(ValueError):
            verify.check_capacity("app", database, starting=True)
        verify.check_capacity("app", database | dict(connections=10), starting=False)
        disk.return_value.free = 20
        with self.assertRaises(ValueError):
            verify.check_capacity("app", database, starting=False)

    def test_preflight_requires_scheduler_and_identical_sql(self):
        """동일한 이름의 SQL이 바뀌었거나 작업 제어 기능이 없으면 후보를 기동하지 않는다."""
        def jar(sql, scheduler=True):
            """실제 자격 증명이나 Docker 없이 작은 실행 JAR을 만든다."""
            archive = ZipFile(io.BytesIO(), "w")
            if scheduler:
                archive.writestr("BOOT-INF/classes/baton/batonback/platform/ScheduledWork.class", b"class")
            for name in NAMES:
                archive.writestr(verify.JAR_PREFIX + name, sql)
            return archive

        image = "test.invalid/baton-backend:" + SHA
        candidate = "b" * 64
        for sql, scheduler in [(b"changed", True), (b"old", False)]:
            with (self.subTest(sql=sql, scheduler=scheduler),
                  patch.object(verify, "container", return_value="old"),
                  patch.object(verify, "read_database", return_value=self.database),
                  patch.object(verify, "check_capacity"),
                  patch.object(verify, "application_jar", side_effect=[jar(b"old"), jar(sql, scheduler)]),
                  patch.object(verify.subprocess, "run") as run):
                run.return_value.stdout = candidate
                with self.assertRaises(ValueError):
                    verify.preflight("app", "backend-blue", "data", image)
                self.assertEqual(["create", "rm"], [call.args[0][1] for call in run.call_args_list])
                self.assertEqual(candidate, run.call_args.args[0][-1])

    def test_verify_targets_selected_slot(self):
        """단일 서비스가 살아 있어도 지정된 후보 이미지의 이력을 검사한다."""
        with (patch.object(verify, "container", side_effect=["target", "db"]) as select,
              patch.object(verify, "check_capacity"),
              patch.object(verify, "packaged_migrations", return_value=EXPECTED) as read,
              patch.object(verify, "read_database", return_value=self.database),
              redirect_stdout(io.StringIO()) as output):
            self.assertEqual(1, verify.verify(SHA, "app", "data", "frontend"))
            self.assertEqual(0, verify.verify(SHA, "app", "data", "backend-green"))
            self.assertEqual(("app", "backend-green"), select.call_args_list[0].args)
            read.assert_called_once_with("target")
            self.assertEqual(MARK, output.getvalue().strip())

    def test_order_is_irrelevant(self):
        """파일 탐색 순서와 이력 반환 순서가 달라져도 동일해야 한다."""
        self.rows.reverse()
        self.assertEqual(("OK", 3, max(EXPECTED), "VALID"), verify.compare(EXPECTED, self.database))
        self.assertEqual(DIGEST, verify.fingerprint(verify.manifest(reversed(NAMES))))

    def test_bad_manifest(self):
        """누락, 중복 버전과 규약에 어긋나는 이름을 배포하지 않는다."""
        for names in ([], NAMES + NAMES, NAMES + ["V20261229101200__copy.sql"], ["x.sql"]):
            with self.subTest(names=names), self.assertRaises(ValueError):
                verify.manifest(names)

    def test_history_must_match_exactly(self):
        """중간 누락, 중복, 다른 파일명, 버전, 종류, 예상 밖의 행을 무시하지 않는다."""
        first, middle, last = self.rows
        for rows in ([], [first, last], [first, first, last], [*self.rows, last],
                     [first, [middle[0], NAMES[2], True, "SQL"], last],
                     [first, [first[0], middle[1], True, "SQL"], last],
                     [first, [*middle[:3], "BASELINE"], last],
                     self.rows + [["20270101000000", "future.sql", True, "SQL"]]):
            with self.subTest(rows=rows):
                self.database["history"] = rows
                self.assertEqual("MISMATCH", verify.compare(EXPECTED, self.database)[0])

    def test_failed_history_and_bad_index(self):
        """유효하지 않은 인덱스 또는 실패 이력이 하나라도 있으면 차단한다."""
        self.database["index"] = False
        self.assertEqual("INDEX", verify.compare(EXPECTED, self.database)[0])
        self.rows[1][2] = False
        self.assertEqual("FAILED_ROW", verify.compare(EXPECTED, self.database)[0])

    def test_container_ambiguity(self):
        """서버가 없거나 같은 서비스가 두 개면 임의로 선택하지 않는다."""
        for output in ("", "a" * 64 + "\n" + "b" * 64):
            with patch.object(subprocess, "run") as run, self.assertRaises(ValueError):
                run.return_value.stdout = output
                verify.container("project", "postgres")

    def test_server_errors_are_sanitized(self):
        """조회 실패, 지연과 잘못된 JSON은 고정 코드만 반환한다."""
        for error, kind in [(subprocess.TimeoutExpired(PRIVATE, 15), "TIMEOUT"),
                            (subprocess.CalledProcessError(1, PRIVATE), "DATABASE"),
                            (ValueError(PRIVATE), "DATABASE")]:
            with (patch.object(verify, "container", return_value="id"),
                  patch.object(verify, "packaged_migrations", return_value=EXPECTED),
                  patch.object(verify, "read_database", side_effect=error), redirect_stdout(io.StringIO()) as out):
                self.assertEqual(1, verify.verify(SHA, "app", "data"))
                self.assertEqual(f"{verify.MARKER} {SHA} {kind} {DIGEST} - - -", out.getvalue().strip())

    def test_server_missing_jar_fails_before_query(self):
        """실행 JAR이 잘못되면 DB를 조회하지 않는다."""
        with (patch.object(verify, "container", return_value="id"),
              patch.object(verify, "packaged_migrations", side_effect=ValueError(PRIVATE)),
              patch.object(verify, "read_database") as read, redirect_stdout(io.StringIO()) as out):
            self.assertEqual(1, verify.verify(SHA, "app", "data"))
            self.assertEqual(f"{verify.MARKER} {SHA} IMAGE - - - -", out.getvalue().strip())
            read.assert_not_called()


def response(output=MARK, status="Success", code=0):
    """가상 명령 응답의 원문은 성공 여부와 관계없이 공개하지 않아야 한다."""
    body = {"status": status, "code": code, "output": f"{PRIVATE}\n{output}\n{PRIVATE}"}
    return subprocess.CompletedProcess([], 0, json.dumps(body).encode(), PRIVATE.encode())


class ReportTest(unittest.TestCase):
    """AWS CLI만 대체하고 결과 대기부터 GitHub 요약 작성까지 실행한다."""

    def execute(self, replies, exit_code):
        """실행 로그와 요약 양쪽의 비공개 정보 노출을 검사한다."""
        with (TemporaryDirectory() as directory, patch.object(report, "checkout_migrations", return_value=EXPECTED),
              patch.object(subprocess, "run", side_effect=replies), patch.object(report.time, "sleep"),
              redirect_stdout(io.StringIO()) as out, redirect_stderr(io.StringIO()) as err):
            path = Path(directory, "summary")
            with patch.dict(os.environ, GITHUB_SHA=SHA, INSTANCE_ID="instance", GITHUB_STEP_SUMMARY=str(path)):
                self.assertEqual(exit_code, report.main("command-id"))
            summary = path.read_text()
            self.assertNotIn(PRIVATE, summary + out.getvalue() + err.getvalue())
            self.assertIn(SHA, summary)
            return summary

    def test_propagation_and_success(self):
        """명령 전파 지연과 진행 중 상태를 지나 정상 결과를 받는다."""
        delay = subprocess.CompletedProcess([], 1, b"", b"InvocationDoesNotExist")
        summary = self.execute([delay, response(status="InProgress"), response()], 0)
        self.assertIn("검증 통과", summary)
        self.assertIn("운영 이력 3건", summary)
        self.assertIn("인덱스 정상", summary)

    def test_ssm_success_alone_is_insufficient(self):
        """구버전 도구, 다른 SHA, 중복, 잘린 결과, 변조한 수치와 인덱스 이상을 모두 거부한다."""
        for line in ("", MARK.replace(SHA, "b" * 40), MARK + "\n" + MARK, MARK[:-3],
                     MARK.replace(" OK ", f" {PRIVATE} "), MARK.replace(DIGEST, "b" * 64),
                     MARK.replace(" 3 ", " 2 "), MARK.replace(max(EXPECTED), min(EXPECTED)),
                     MARK.replace("VALID", "INVALID"), MARK.replace("OK", "MISMATCH")):
            with self.subTest(line=line):
                self.assertIn("검증 실패", self.execute([response(line)], 1))

    def test_capacity_failure_is_visible(self):
        """자원 부족으로 전환을 보류한 경우 DB 이력 불일치와 구분한다."""
        line = f"{verify.MARKER} {SHA} CAPACITY {DIGEST} - - -"
        self.assertIn("메모리", self.execute([response(line)], 1))

    def test_server_error_and_collection_error_are_distinct(self):
        """서버에서 거부한 경우와 결과를 가져오지 못한 경우를 구분한다."""
        self.assertIn("앱 기동", self.execute([response("", "Failed", 1)], 1))
        self.assertIn("서버 도구 버전", self.execute([response("")], 1))
        marker = f"{verify.MARKER} {SHA} DATABASE {DIGEST} - - -"
        self.assertIn("조회할 수 없습니다", self.execute([response(marker, "Failed", 1)], 1))
        denied = subprocess.CompletedProcess([], 1, b"", PRIVATE.encode())
        self.assertIn("수집 실패", self.execute([denied], 1))
        self.assertIn("시간 초과", self.execute([subprocess.TimeoutExpired(PRIVATE, 30)], 1))

    def test_command_failure_overrides_marker(self):
        """검사 후 정상 버전 기록에 실패해도 성공으로 처리할 수 없다."""
        for reply in (response(status="Failed"), response(code=1), response(code=False), response(status="TimedOut")):
            self.assertIn("실패 또는 중단", self.execute([reply], 1))


if __name__ == "__main__":
    unittest.main()
