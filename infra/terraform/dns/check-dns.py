"""가비아에서 별도 확인한 전체 목록을 각 권한 DNS 서버와 대조한다. 레코드 값은 출력하지 않는다."""

import json
import pathlib
import re
import shlex
import subprocess
import sys

DOMAIN = "baton26.kr."
GABIA = {"ns.gabia.co.kr.", "ns1.gabia.co.kr.", "ns.gabia.net."}


def answers(server, name, kind):
    """비재귀 응답의 정상 상태와 권한 플래그를 먼저 확인한다."""
    result = subprocess.run(
        ["dig", "+time=4", "+tries=2", "+norecurse", "+noall", "+comments", "+answer",
         "@" + server, name, kind], check=True, capture_output=True, text=True, timeout=15
    )
    if "status: NOERROR," not in result.stdout or not re.search(r"flags: [^;]*\baa\b", result.stdout):
        raise SystemExit(f"{server} {kind} 정상 권한 응답이 없습니다.")
    return [line.split(None, 4) for line in result.stdout.splitlines()
            if line and not line.startswith(";")]


def normalize(kind, value):
    """도메인의 끝점과 DNS TXT 문자열 분할 표기만 정규화한다."""
    if kind in ("CNAME", "MX", "SRV", "NS"):
        return value.lower().rstrip(".") + "."
    if kind == "TXT" and value.startswith('"'):
        return "".join(shlex.split(value))
    return value


def check(records, servers):
    """위임 전에도 전체 서버를 직접 지정해 대상·값·TTL을 비교한다."""
    for server in sorted(servers):
        ns = answers(server, DOMAIN, "NS")
        if {row[4].lower() for row in ns} != servers:
            raise SystemExit(f"{server} 네임서버 집합 불일치")
        for key, expected in records.items():
            label, kind = key.split("/")
            name = DOMAIN if label == "@" else f"{label}.{DOMAIN}"
            rows = answers(server, name, kind)
            found = {(int(ttl), normalize(kind, value)) for host, ttl, _, rtype, value in rows
                     if host.lower() == name and rtype == kind}
            wanted = {(expected["ttl"], normalize(kind, v)) for v in expected["values"]}
            if not found or found != wanted:
                raise SystemExit(f"{server} {key} 값 또는 TTL 불일치")
        print(f"{server} NS와 {len(records)}개 레코드 집합 일치")


def main():
    """정해진 이전 서버 및 Terraform에서 출력한 Route 53 서버 4개만 받는다."""
    if len(sys.argv) not in (2, 6):
        raise SystemExit("python3 check-dns.py <terraform.tfvars.json> [네임서버 4개]")
    records = json.loads(pathlib.Path(sys.argv[1]).read_text())["records"]
    if not {"@/A", "www/CNAME"}.issubset(records):
        raise SystemExit("기본 주소와 www를 확인하세요.")
    check(records, GABIA)
    if len(sys.argv) == 6:
        servers = {normalize("NS", server) for server in sys.argv[2:]}
        if len(servers) != 4 or not all(
                re.fullmatch(r"ns-\d+\.awsdns-\d+\.(com|net|org|co\.uk)\.", s) for s in servers):
            raise SystemExit("Route 53 네임서버 목록을 확인하세요.")
        check(records, servers)


if __name__ == "__main__":
    main()
