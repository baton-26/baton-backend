"""설치 묶음이 예상하지 못한 대상에서 생성되지 않는지 확인한다."""
from pathlib import Path
import subprocess
import unittest

SCRIPTS = Path(__file__).resolve().parent.parent


class PackageTest(unittest.TestCase):
    """Git 상태나 AWS 인증 전에 입력 오류를 거부해야 한다."""

    def test_invalid_targets(self):
        """Bash 버전에 상관없이 계정·서버·EBS가 틀리면 SSM 명령은 비어 있어야 한다."""
        account = "123456789012"
        instance = "i-0123456789abcdef0"
        volume = "vol-0123456789abcdef0"
        for args in ([], [account, instance], ["bad", instance, volume], [account, "*", volume],
                     [account, instance, "vol-0"], [account, instance, volume, "extra"]):
            for job in ("backup", "monitoring"):
                with self.subTest(job=job, args=args):
                    result = subprocess.run(["bash", SCRIPTS / job / "package.sh", *args], capture_output=True)
                    self.assertEqual(2, result.returncode)
                    self.assertEqual(b"", result.stdout)


if __name__ == "__main__":
    unittest.main()
