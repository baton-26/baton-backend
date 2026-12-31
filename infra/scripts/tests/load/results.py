"""k6 측정의 표본 누락을 검사하고 일반 요청과 고정 주기 관측을 따로 집계한다."""
import json
import math
import sys
from pathlib import Path


def counts(rows):
    """성공한 요청만으로 최근접 순위 p95를 계산한다. 502는 전체 5xx에도 포함된다."""
    if not rows:
        raise ValueError("조회 표본이 없습니다.")
    ok = sorted(ms for _, _, _, _, kind, ms in rows if kind == "ok")
    failed = len(rows) - len(ok)
    stats = dict(requests=len(rows), failed=failed,
                 http502=sum(row[3] == 502 for row in rows),
                 http5xx=sum(500 <= row[3] < 600 for row in rows),
                 p95Ms=round(ok[math.ceil(len(ok) * 0.95) - 1], 2) if ok else None)
    for kind in ("timeout", "connection", "session", "content"):
        stats[kind] = sum(row[4] == kind for row in rows)
    stats["rates"] = {key: round(stats[key] / len(rows), 6)
                      for key in ("failed", "http502", "http5xx", "timeout", "connection")}
    return stats


def probes(rows, seconds):
    """요청을 시작한 순서로 정렬해 첫 실패에서 다음 정상 표본까지의 구간을 합산한다."""
    rows = sorted(rows)
    result = counts(rows)
    if len(rows) < seconds * 4 - 1 or rows[0][4] != "ok" or rows[-1][4] != "ok":
        raise ValueError("관측 부족 또는 시작·복귀 확인 실패")
    gap = max(b[0] - a[0] for a, b in zip(rows, rows[1:]))
    if gap > 500 or rows[-1][0] - rows[0][0] < seconds * 1000 - 750:
        raise ValueError("관측 간격이 너무 크거나 측정 시간이 부족합니다.")
    spans = []
    since = None
    for at, _, _, _, kind, _ in rows:
        if kind != "ok" and since is None:
            since = at
        if kind == "ok" and since is not None:
            spans.append(at - since)
            since = None
    return dict(result, maxGapMs=gap, incidents=len(spans), observedMs=sum(spans),
                longestMs=max(spans, default=0), firstMs=rows[0][0], lastMs=rows[-1][0])


def summarize(rows, seconds, members, dropped):
    """예약 부하가 빠지거나 회원 조회가 없으면 무중단 판정을 하지 않는다."""
    if dropped != 0:
        raise ValueError("부하 발생기가 관측을 누락했습니다.")
    reads = [row for row in rows if row[1] == "browse"]
    if len(reads) < members * seconds / 7 or not {"home", "me"} <= {row[2] for row in reads}:
        raise ValueError("일반 회원 조회 표본 부족")
    return dict(seconds=seconds, members=members, intervalMs=250, browse=counts(reads),
                **{page: probes([r for r in rows if r[1:3] == ["probe", page]], seconds)
                   for page in ("home", "me")})


def checked_result(stats, deployment):
    """배포 전후가 관측 범위에 들어온 경우에만 한 회차 결과를 채택한다."""
    for page in ("home", "me"):
        if not (stats[page]["firstMs"] + 2000 <= deployment["startMs"] <
                deployment["endMs"] <= stats[page]["lastMs"] - 2000):
            raise ValueError("배포 전후의 정상 관측 시간이 부족합니다.")
    groups = [stats[name] for name in ("browse", "home", "me")]
    return dict(stats, **deployment, clean=all(group["failed"] == 0 for group in groups))


def compare(before, after):
    """두 방식의 조건을 대조한다. 기준이 0이거나 성공 표본이 없으면 개선율을 비워 둔다."""
    if before["method"] != "legacy" or after["method"] != "bluegreen":
        raise ValueError("기존 방식과 Blue-Green 순서로 지정하세요.")
    for key in ("environment", "service", "outcome", "images", "members", "seconds", "intervalMs"):
        if before[key] != after[key]:
            raise ValueError("비교 조건 불일치 " + key)
    page = "me" if before["service"] == "backend" else "home"
    result = {}
    for metric in ("failed", "http502", "http5xx", "timeout", "connection", "observedMs", "p95Ms"):
        old, new = before[page][metric], after[page][metric]
        result[metric] = dict(legacy=old, bluegreen=new,
                              reductionPct=round(100 * (old - new) / old, 2) if old and new is not None else None)
    return dict(probe=page, metrics=result, clean=after["clean"])


if __name__ == "__main__":
    if sys.argv[1] == "join":
        result = checked_result(*(json.loads(Path(path).read_text()) for path in sys.argv[2:]))
    elif sys.argv[1] == "compare":
        result = compare(*(json.loads(Path(path).read_text()) for path in sys.argv[2:]))
    else:
        folder = Path(sys.argv[1])
        events = [json.loads(line) for line in (folder / "events").read_text().splitlines()]
        dropped = json.loads((folder / "summary").read_text())["dropped"]
        result = summarize(events, int(sys.argv[2]), int(sys.argv[3]), dropped)
    print(json.dumps(result))
