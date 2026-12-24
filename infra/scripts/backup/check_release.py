"""배포 PR과 서버 교체 직전에 CloudWatch의 운영 DB 백업 상태를 확인한다."""
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import re
import subprocess
import sys


METRICS = {"backup": "BackupHealthy", "wal": "WalHealthy", "collector": "CollectorHealthy"}
MAX_AGE = timedelta(minutes=3)
KST = timezone(timedelta(hours=9))


@dataclass(frozen=True)
class Result:
    """원본 응답이나 인스턴스 번호 없이 표시할 수 있는 한 지표의 판정이다."""

    observed: datetime | None
    error: str = ""


def query(instance, now):
    """기존 수집기의 서울 리전 지표 세 개만 한 번에 읽는다."""
    queries = []
    for key, name in METRICS.items():
        metric = {"Namespace": "Baton/Production", "MetricName": name,
                  "Dimensions": [{"Name": "InstanceId", "Value": instance}]}
        # 같은 분에 재전송된 값 중 하나라도 0이면 그 분은 실패다.
        queries.append({"Id": key, "MetricStat": {"Metric": metric, "Period": 60, "Stat": "Minimum"}})
    response = subprocess.run(
        ["aws", "cloudwatch", "get-metric-data", "--region", "ap-northeast-2",
         "--start-time", (now - timedelta(minutes=10)).isoformat(), "--end-time", now.isoformat(),
         "--metric-data-queries", json.dumps(queries), "--scan-by", "TimestampDescending",
         "--output", "json", "--no-cli-pager", "--no-paginate"],
        capture_output=True, check=True, timeout=35)
    return json.loads(response.stdout)


def evaluate(row, now):
    """응답 순서를 가정하지 않고 가장 최근 관측값을 판정한다."""
    if row is None:
        return Result(None, "지표 누락")
    if row.get("StatusCode") != "Complete" or row.get("Messages"):
        return Result(None, "조회 미완료")
    times, values = row.get("Timestamps"), row.get("Values")
    if not isinstance(times, list) or not isinstance(values, list) or len(times) != len(values):
        return Result(None, "응답 형식 오류")
    if not times:
        return Result(None, "최근 10분간 관측 없음")

    observed = [datetime.fromisoformat(t.replace("Z", "+00:00")) for t in times]
    if any(t.tzinfo is None for t in observed) or len(set(observed)) != len(observed):
        return Result(None, "관측 시각 오류")
    latest = max(observed)
    if latest > now:
        return Result(latest, "미래 시각")
    if now - latest > MAX_AGE:
        return Result(latest, "관측 후 3분 초과")
    value = values[observed.index(latest)]
    if type(value) not in (int, float) or value not in (0, 1):
        return Result(latest, "지표 값 오류")
    return Result(latest, "" if value == 1 else "비정상")


def inspect(response, now):
    """세 값이 모두 같은 최신 수집 주기에 속할 때만 통과시킨다."""
    rows = response["MetricDataResults"]
    if response.get("NextToken") or response.get("Messages"):
        return failed("일부 결과만 수신")
    by_id = {row["Id"]: row for row in rows}
    if len(by_id) != len(rows) or not by_id.keys() <= METRICS.keys():
        return failed("지표 식별 오류")
    results = {key: evaluate(by_id.get(key), now) for key in METRICS}
    # 수집기는 한 요청으로 발행한다. 뒤늦게 도착한 과거 정상값을 다른 분의 값과 섞지 않는다.
    if all(not item.error for item in results.values()) and len({r.observed for r in results.values()}) != 1:
        return {key: Result(item.observed, "수집 시각 불일치") for key, item in results.items()}
    return results


def failed(reason):
    """조회 자체에 실패한 경우에도 누락 없이 세 항목 모두 차단 사유를 남긴다."""
    return {key: Result(None, reason) for key in METRICS}


def check(instance):
    """시계는 응답 후 다시 읽고 AWS 오류 원문과 요청 인수를 로그에서 제외한다."""
    if not re.fullmatch(r"i-[0-9a-f]{17}", instance):
        return failed("운영 인스턴스 설정 오류")
    try:
        response = query(instance, datetime.now(timezone.utc))
        return inspect(response, datetime.now(timezone.utc))
    except subprocess.TimeoutExpired:
        return failed("CloudWatch 조회 시간 초과")
    except (OSError, subprocess.CalledProcessError):
        return failed("CloudWatch 조회 실패 · 권한과 연결 확인")
    except (KeyError, TypeError, ValueError, AttributeError, OverflowError):
        return failed("CloudWatch 응답 형식 오류")


def main():
    """같은 판정을 로컬 표준 출력과 GitHub Actions 실행 요약에 기록한다."""
    results = check(os.environ.get("BATON_INSTANCE_ID", ""))
    passed = all(not item.error for item in results.values())
    lines = ["## 운영 DB 백업 검사 · " + ("통과" if passed else "실패"), "",
             "| 지표 | 관측 시각 (KST) | 판정 |", "|---|---|---|"]
    for key, item in results.items():
        stamp = item.observed.astimezone(KST).strftime("%Y-%m-%d %H:%M") if item.observed else "—"
        lines.append(f"| {METRICS[key]} | {stamp} | {item.error or '정상'} |")
    if not passed:
        lines += ["", "백업·WAL·수집기와 조회 권한을 점검하고 새 지표가 도착한 뒤 전체 작업을 다시 실행하세요."]
    summary = "\n".join(lines) + "\n"
    print(summary, end="")
    if path := os.environ.get("GITHUB_STEP_SUMMARY"):
        with Path(path).open("a", encoding="utf-8") as file:
            file.write(summary)
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
