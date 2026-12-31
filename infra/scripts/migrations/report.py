"""Release CD에서 이번 SSM 명령과 배포 커밋의 마이그레이션 검사 결과만 공개한다."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

from verify import MARKER, SHA, fingerprint, manifest


MIGRATIONS = Path(__file__).resolve().parents[3] / "src/main/resources/db/migration"
RESULTS = {
    "OK": "서버 검증 통과",
    "IMAGE": "배포한 JAR의 SQL 목록을 읽을 수 없습니다.",
    "DATABASE": "운영 DB의 이력과 인덱스를 조회할 수 없습니다.",
    "CAPACITY": "백엔드 전환 전 메모리, 디스크, DB 연결 여유와 잠금 대기를 확인하세요.",
    "TIMEOUT": "서버의 마이그레이션 검사 시간이 초과됐습니다.",
    "FAILED_ROW": "Flyway 이력에 실패한 항목이 있습니다.",
    "MISMATCH": "DB에 적용한 버전 또는 파일 목록이 배포한 JAR과 다릅니다.",
    "INDEX": "운영자 추천 인덱스가 없거나 정의 또는 상태가 다릅니다.",
}
INDEX = {"VALID": "정상", "INVALID": "이상", "-": "미확인"}


def checkout_migrations():
    """배포할 소스의 SQL 목록을 가져와 서버에 다른 버전이 설치된 경우를 구별한다."""
    return manifest(path.name for path in MIGRATIONS.rglob("*")
                    if path.is_file() and path.suffix.lower() == ".sql")


def wait_for_command(instance, command_id):
    """대상 명령의 최종 상태를 기다린다. AWS와 SSM의 출력은 오류 메시지에도 포함하지 않는다."""
    deadline = time.monotonic() + 1320
    while time.monotonic() < deadline:
        response = subprocess.run([
            "aws", "ssm", "get-command-invocation", "--instance-id", instance,
            "--command-id", command_id, "--output", "json", "--no-cli-pager",
            "--query", "{status:Status,code:ResponseCode,output:StandardOutputContent}",
        ], capture_output=True, timeout=30)
        if response.returncode:
            # 전송 직후 명령이 아직 전파되지 않은 동안만 다시 조회한다.
            if b"InvocationDoesNotExist" not in response.stderr:
                raise RuntimeError("SSM unavailable")
        else:
            invocation = json.loads(response.stdout)
            if invocation["status"] not in {"Pending", "InProgress", "Delayed", "Cancelling"}:
                return invocation
        time.sleep(5)
    raise TimeoutError("SSM deadline")


def evaluate(invocation, sha, expected, summary):
    """성공한 명령에서 현재 커밋과 일치하는 하나의 정상 결과가 확인돼야 통과한다."""
    deployed = (invocation["status"] == "Success" and type(invocation["code"]) is int
                and invocation["code"] == 0)
    summary.append("- SSM 배포 명령 " + ("성공" if deployed else "실패 또는 중단"))
    lines = [line for line in invocation["output"].splitlines() if line.startswith(MARKER)]
    if not lines and not deployed:
        summary.append("- 서버 검증을 확인하지 못했습니다. 앱 기동, Flyway 실행과 복귀 상태를 확인하세요.")
        return False
    if len(lines) != 1:
        summary.append("- 검증 결과 누락 또는 중복. 서버 도구 버전과 SSM 명령을 확인하세요.")
        return False

    fields = lines[0].split(" ")
    if len(fields) != 7 or fields[:2] != [MARKER, sha]:
        summary.append("- 검증 결과 형식이나 대상 커밋이 일치하지 않습니다.")
        return False

    _, _, result, digest, count, latest, index = fields
    if (result not in RESULTS or index not in INDEX or not re.fullmatch(r"[0-9]{1,7}|-", count)
            or not re.fullmatch(r"[0-9]{14}|-", latest) or not re.fullmatch(r"[0-9a-f]{64}|-", digest)):
        summary.append("- 검증 결과 형식 오류. 원문은 표시하지 않습니다.")
        return False

    summary.append("- 운영 이력 미확인" if count == "-" else f"- 운영 이력 {count}건 · 최근 성공 버전 {latest}")
    summary.append(f"- operator_recommendation_request 인덱스 {INDEX[index]}")
    if digest != "-" and digest != fingerprint(expected):
        summary.append("- 배포 커밋과 JAR의 SQL 목록이 다릅니다.")
        return False
    if result != "OK":
        summary.append(f"- {RESULTS[result]}")
        return False
    if (digest == "-" or count != str(len(expected)) or latest != max(expected) or index != "VALID"):
        summary.append("- 성공 표시와 검증 수치가 일치하지 않습니다.")
        return False
    summary.append(f"- {RESULTS[result]}")
    return deployed


def main(command_id):
    """조회 실패와 서버 검증 실패를 구분하고 허용한 값만 Actions 요약에 쓴다."""
    sha = os.environ["GITHUB_SHA"]
    if not SHA.fullmatch(sha):
        return 1
    summary = [f"- 배포 커밋 {sha}"]
    passed = False
    try:
        expected = checkout_migrations()
        summary.append(f"- 배포 대상 {len(expected)}건 · 최신 버전 {max(expected)}")
        invocation = wait_for_command(os.environ["INSTANCE_ID"], command_id)
        passed = evaluate(invocation, sha, expected, summary)
    except (TimeoutError, subprocess.TimeoutExpired):
        summary.append("- SSM 결과 대기 시간 초과. 배포와 복귀 상태를 별도로 확인하세요.")
    except (OSError, RuntimeError, ValueError, KeyError, TypeError, AttributeError):
        summary.append("- 결과 수집 실패. 배포 커밋과 SSM 명령 상태를 확인하세요.")
    title = "운영 DB 마이그레이션 검증 " + ("통과" if passed else "실패")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as output:
        print(f"## {title}", "", *summary, sep="\n", file=output)
    print(title)
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
