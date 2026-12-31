"""두 시험 서버의 CPU와 메모리, 배포 시험 대상의 DB 연결 수를 같은 구간에서 비교한다."""
import json
import re
import subprocess
import sys
import time
from pathlib import Path

LOG = Path("/run/baton-load-stats")


def counters():
    """Linux의 누적 CPU 틱에서 게스트 중복과 유휴·입출력 대기를 제외한다."""
    ticks = [int(value) for value in Path("/proc/stat").read_text().splitlines()[0].split()[1:9]]
    return sum(ticks), sum(ticks[:3]) + sum(ticks[5:7])


def connections(container):
    """격리한 PostgreSQL의 현재 DB 연결만 센다. 관찰에 사용한 자신의 연결은 제외한다."""
    if not re.fullmatch("[0-9a-f]{64}", container):
        raise ValueError("DB 컨테이너 ID 오류")
    sql = ("SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() "
           "AND backend_type='client backend' AND pid<>pg_backend_pid()")
    return int(subprocess.check_output(["docker", "exec", container, "psql", "-XAtq", "-U", "postgres",
                                        "-d", "baton", "-c", sql], timeout=3))


def sample(log=LOG, container=None):
    """부하가 끝나지 않아도 15분만 수집한다. 메모리는 커널의 가용량으로 계산한다."""
    previous, busy = counters()
    with log.open("x") as stream:
        for _ in range(450):
            time.sleep(2)
            current, active = counters()
            cpu = 100 * (active - busy) / (current - previous)
            previous, busy = current, active
            mem = dict((line.split()[0], int(line.split()[1]))
                       for line in Path("/proc/meminfo").read_text().splitlines())
            memory = 100 * (1 - mem["MemAvailable:"] / mem["MemTotal:"])
            db = [connections(container)] if container else []
            print(time.time(), cpu, memory, mem["MemAvailable:"] / 1024, *db, file=stream, flush=True)


def summarize(rows, start):
    """증원 10초 후의 60초씩만 비교한다. 불충분한 자료로 평균을 내지 않는다."""
    result = []
    for index, vus in enumerate((10, 50, 100)):
        begin = start + 70 * index + 10
        points = [row for row in rows if begin + 2 <= row[0] <= begin + 60]
        if len(points) < 25:
            raise ValueError(f"{vus}명 구간의 표본 부족")
        _, cpu, memory, available = zip(*points)
        result.append(dict(vus=vus, samples=len(points), cpuAvg=round(sum(cpu) / len(cpu), 1),
                           cpuMax=round(max(cpu), 1), memoryMax=round(max(memory), 1),
                           availableMinMiB=round(min(available))))
    return result


def compare_window(rows, start, end, target):
    """동일한 웹 관측 구간의 서버 사용량을 비교한다. 표본이 끊겼을 때는 최대값을 보고하지 않는다."""
    points = [row for row in rows if start <= row[0] <= end]
    if (len(points) < (end - start) / 3 or not points or points[0][0] > start + 5
            or points[-1][0] < end - 5 or any(b[0] - a[0] > 5 for a, b in zip(points, points[1:]))
            or any(len(row) != (5 if target else 4) for row in points)):
        raise ValueError("배포 시험 중 자원 표본 누락")
    _, cpu, memory, available, *db = zip(*points)
    values = dict(samples=len(cpu), cpuAvg=round(sum(cpu) / len(cpu), 1), cpuMax=round(max(cpu), 1),
                  memoryMax=round(max(memory), 1), availableMinMiB=round(min(available)))
    if target:
        values["dbConnectionsMax"] = int(max(db[0]))
    return values


if __name__ == "__main__":
    if sys.argv[1] == "observe":
        database = Path("/run/baton-load-db").read_text().strip() if Path("/run/baton-load-target").exists() else None
        sample(Path(sys.argv[2]), database)
    elif sys.argv[1] == "window":
        records = [list(map(float, line.split())) for line in Path(sys.argv[2]).read_text().splitlines()]
        print(json.dumps(compare_window(records, int(sys.argv[3]) / 1000, int(sys.argv[4]) / 1000,
                                        Path("/run/baton-load-target").exists())))
    elif sys.argv[1] == "sample":
        sample()
    else:
        lines = LOG.read_text().splitlines()
        print(json.dumps(summarize([list(map(float, line.split())) for line in lines],
                                   int(sys.argv[1]) / 1000)))
