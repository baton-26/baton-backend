"""네트워크 없이 SSM 전달 범위와 서버·지표 검사를 확인한다."""
import io
import tarfile
import unittest
from unittest.mock import patch

import exercise
import sample


class LoadTest(unittest.TestCase):
    """잘못된 서버 또는 불완전한 측정을 성공으로 처리하지 않는다."""

    def test_bundle(self):
        """실행기에는 앱 구성이나 디스크 도구를 전달하지 않는다."""
        for role in exercise.IPS:
            with tarfile.open(fileobj=io.BytesIO(exercise.bundle(role))) as tar:
                names = tar.getnames()
                self.assertTrue(all(item.isfile() for item in tar))
            self.assertIn(f"{exercise.LOAD}/sample.py", names)
            self.assertFalse(any(".env" in n or ".tf" in n or ".pem" in n for n in names))
            self.assertEqual("infra/terraform/prod/prepare-new-disk.sh" in names, role == "target")
            self.assertEqual(f"{exercise.LOAD}/scenario.js" in names, role == "runner")
            self.assertLess(len(str(exercise.upload(role))), 48000)

    def test_reject_mismatch(self):
        """예상한 IP여도 운영 태그가 있으면 SSM 호출 전에 멈춘다."""
        output = '{"instances":{"value":{"target":"i-1","runner":"i-2"}},"test_volume":{"value":"vol-0123456789abcdef0"}}'
        server = {"Tags": [{"Key": "Environment", "Value": "prod"}],
                  "PrivateIpAddress": "10.74.3.10", "State": {"Name": "running"}}
        responses = [{"Account": "123456789012"}, {"Reservations": [{"Instances": [server]}]}]
        with patch.object(exercise.subprocess, "check_output", return_value=output), \
                patch.object(exercise, "aws", side_effect=responses) as calls:
            with self.assertRaisesRegex(RuntimeError, "인스턴스 불일치"):
                exercise.targets("abcdef01")
            self.assertEqual(calls.call_count, 2)

    def test_steady_windows(self):
        """증원 중 CPU는 집계에서 빼고 표본이 부족하면 거절한다."""
        rows = [(t, 100 if (t - 1) % 70 < 10 else 20, 60, 1234) for t in range(2, 211, 2)]
        values = sample.summarize(rows, 0)
        self.assertEqual([v["vus"] for v in values], [10, 50, 100])
        self.assertTrue(all(v["cpuMax"] == 20 for v in values))
        with self.assertRaises(ValueError):
            sample.summarize(rows[:-15], 0)


if __name__ == "__main__":
    unittest.main()
