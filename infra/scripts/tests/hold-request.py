"""격리된 Nginx가 요청을 받은 뒤 응답 전까지 이전 백엔드를 보존하는지 확인한다."""
from http.client import HTTPResponse
import json
from pathlib import Path
import re
import socket
import ssl
import subprocess
import sys
import time


def wait_for_drain(root, retiring):
    """대상과 상태가 일치할 때까지 요청 본문의 마지막 바이트를 보류한다."""
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        state = json.loads((root / "state/bluegreen.json").read_text())
        if state["phase"] == "draining":
            record = state["drain"]
            assert record["retire"]["service"] == retiring
            # 정리 명령이 진입한 뒤에도 이 요청이 끝나기 전에는 종료 신호를 보낼 수 없다.
            time.sleep(1)
            status = subprocess.check_output(
                ["docker", "inspect", "--format", "{{.State.Running}}", record["slots"][retiring]],
                text=True, timeout=5)
            assert status.strip() == "true"
            return
        time.sleep(0.1)
    raise TimeoutError("이전 요청을 처리하는 상태로 전환되지 않았습니다.")


def hold_request(root, port, retiring):
    """100 Continue를 받은 기존 TLS 연결로 전환 후에도 같은 API의 정상적인 401을 받는다."""
    assert re.fullmatch(r"/tmp/baton-https\.[a-zA-Z0-9]{8}", str(root))
    context = ssl.create_default_context(cafile=str(root / "ca.crt"))
    with socket.create_connection(("127.0.0.1", port), timeout=8) as local, \
            context.wrap_socket(local, server_hostname="www.baton26.kr") as tls:
        tls.sendall(b"GET /api/v1/auth/me HTTP/1.1\r\nHost: www.baton26.kr\r\n"
                    b"Content-Length: 1\r\nExpect: 100-continue\r\nConnection: close\r\n\r\n")
        with tls.makefile("rb") as interim:
            assert interim.readline() == b"HTTP/1.1 100 Continue\r\n"
            assert interim.readline() == b"\r\n"
        (root / ("holding-" + retiring)).touch()
        wait_for_drain(root, retiring)
        tls.sendall(b" ")
        with HTTPResponse(tls) as response:
            response.begin()
            assert response.status == 401
            assert json.load(response)["code"] == "AUTH_LOGIN_REQUIRED"


if __name__ == "__main__":
    hold_request(Path(sys.argv[1]), int(sys.argv[2]), sys.argv[3])
