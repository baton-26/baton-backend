"""운영 서버 없이 서비스의 CLI 선택과 설치 전 실패 처리를 검증한다."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class CliPreflightTest(unittest.TestCase):
    """systemd-run을 대체해 실제 실행 환경과 검사 명령을 비교한다."""

    def setUp(self):
        """별도 디렉터리에서만 검사하고 실제 AWS CLI와 systemd는 호출하지 않는다."""
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for name in ("check-aws-cli.sh", "baton-monitoring.service"):
            shutil.copy(Path(__file__).with_name(name), self.root)
        runner = self.root / "systemd-run"
        runner.write_text("""#!/bin/bash
printf '%s\\n' "$@" > arguments
echo "$VERSION"
exit "$RESULT"
""")
        runner.chmod(0o700)

    def preflight(self, version="aws-cli/2.35.21", result=0):
        """모의 버전 문자열과 종료 코드를 실제 검사 스크립트에 전달한다."""
        env = dict(os.environ, PATH=f"{self.root}:/usr/bin:/bin", VERSION=version, RESULT=str(result))
        return subprocess.run(["bash", "check-aws-cli.sh"], cwd=self.root, env=env, capture_output=True)

    def test_protected_service_uses_packaged_cli(self):
        """Snap 실행기를 제외하고 서비스와 같은 보호 설정으로 버전만 확인한다."""
        self.assertEqual(0, self.preflight().returncode)
        args = (self.root / "arguments").read_text().splitlines()
        self.assertIn("--setenv=PATH=/usr/local/bin:/usr/bin:/bin:/snap/aws-cli/current/bin", args)
        for setting in ("ProtectHome=true", "ProtectSystem=strict", "NoNewPrivileges=true", "PrivateTmp=true"):
            self.assertIn("--property=" + setting, args)
        self.assertEqual(["/usr/bin/env", "aws", "--version"], args[-3:])

    def test_rejects_old_cli_or_failed_start(self):
        """실행기가 실패하면 버전 출력이 있어도 설치를 막는다."""
        for version, result in [("aws-cli/1.40", 0), ("", 1), ("aws-cli/2.35.21", 1)]:
            with self.subTest(version=version, result=result):
                self.assertNotEqual(0, self.preflight(version, result).returncode)

    def test_missing_path_fails_before_execution(self):
        """서비스 경로가 사라지면 관리자의 PATH로 대체하지 않는다."""
        (self.root / "baton-monitoring.service").write_text("[Service]\nProtectHome=true\n")
        self.assertNotEqual(0, self.preflight().returncode)
        self.assertFalse((self.root / "arguments").exists())
