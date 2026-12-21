"""두 시험 서버에서 같은 60초 구간의 CPU와 메모리를 읽는다. 원시 자료는 /run에만 둔다."""
import json
import sys
import time
from pathlib import Path

LOG = Path("/run/baton-load-stats")


def counters():
    """Linux의 누적 CPU 틱에서 게스트 중복과 유휴·입출력 대기를 제외한다."""
    ticks = [int(value) for value in Path("/proc/stat").read_text().splitlines()[0].split()[1:9]]
    return sum(ticks), sum(ticks[:3]) + sum(ticks[5:7])


def sample():
    """부하가 끝나지 않아도 15분만 수집한다. 메모리는 커널의 가용량으로 계산한다."""
    previous, busy = counters()
    with LOG.open("x") as stream:
        for _ in range(450):
            time.sleep(2)
            current, active = counters()
            cpu = 100 * (active - busy) / (current - previous)
            previous, busy = current, active
            mem = dict((line.split()[0], int(line.split()[1]))
                       for line in Path("/proc/meminfo").read_text().splitlines())
            memory = 100 * (1 - mem["MemAvailable:"] / mem["MemTotal:"])
            print(time.time(), cpu, memory, mem["MemAvailable:"] / 1024, file=stream, flush=True)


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


if __name__ == "__main__":
    if sys.argv[1] == "sample":
        sample()
    else:
        lines = LOG.read_text().splitlines()
        print(json.dumps(summarize([list(map(float, line.split())) for line in lines],
                                   int(sys.argv[1]) / 1000)))
