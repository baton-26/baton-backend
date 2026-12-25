"""시험 실행기에서만 한 명씩 실제 회원 화면을 연다. k6와 동시에 실행하지 않는다."""
import http.client
import json
import re
import socket
import ssl
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread
from urllib.parse import urlsplit

WEB = "www.baton26.kr"
PRIVATE = "load.baton.invalid"
MATCH = "00000000-0000-4000-8000-000000000002"
PAGES = {"/", "/auth", "/owner", "/instructor/profile", "/proposals", "/matches/" + MATCH, "/interviews"}
STATIC = re.compile(r"^/(?:_next/static|brand)/(?:[a-zA-Z0-9_./@~+\[\]()-]|%5[BbDd]|%28|%29)+$")
API = re.compile(r"^/api/v1/(auth/(me|csrf)|regions|academies|job-requests|instructors/me/(profile|excluded-academies)"
                 r"|recommendations(?:/" + MATCH + r")?|interviews(?:/hiring-results)?)$")


def destination(site, method, path):
    """공개 사이트에는 정해진 웹 문서와 정적 파일의 GET만 전달한다."""
    if method == "POST" and path == "/api/v1/auth/login":
        return PRIVATE
    if method != "GET" or ".." in path or "\\" in path:
        return None
    if API.fullmatch(path):
        return PRIVATE
    if path in PAGES or STATIC.fullmatch(path) or path in {"/favicon.ico", "/icon.svg"}:
        return site
    return None


def outbound(headers, api):
    """프론트에는 세션 유무만 표시한다. 실제 가상 계정 쿠키와 CSRF는 격리 API만 받는다."""
    result = {"Accept": headers.get("Accept", "*/*"), "User-Agent": headers.get("User-Agent", "Baton")}
    if api:
        for key in ("Cookie", "Content-Type", "X-XSRF-TOKEN"):
            if key in headers:
                result[key] = headers[key]
        result["Origin"] = "https://" + WEB
    elif "__Host-baton-access=" in headers.get("Cookie", ""):
        result["Cookie"] = "__Host-baton-access=presence"
    return result


class Target(http.client.HTTPSConnection):
    """외부 DNS를 쓰지 않고 시험용 사설 IP와 시험 CA로만 연결한다."""

    def connect(self):
        """사설 주소에 연결하고 인증서의 .invalid 이름까지 검증한다."""
        raw = socket.create_connection(("10.74.3.10", 18443), timeout=8)
        self.sock = self._context.wrap_socket(raw, server_hostname=PRIVATE)


class Relay(BaseHTTPRequestHandler):
    """실행기의 루프백 한 곳에서 두 프론트에 같은 API 경로를 제공한다."""

    def log_message(self, *args):
        """기본 URL·요청 로그는 남기지 않는다."""

    def do_GET(self):
        """페이지와 API를 분리하고 리다이렉트나 외부 송신을 거절한다."""
        url = urlsplit(self.path)
        host = destination(self.server.site, self.command, url.path)
        if (not host or url.netloc or url.scheme or self.path.startswith("//") or
                self.headers.get("Host") != "127.0.0.1:" + str(self.server.server_port)):
            self.send_error(404)
            return
        api = url.path.startswith("/api/")
        if host == PRIVATE:
            conn = Target(PRIVATE, context=self.server.ca, timeout=8)
        else:
            conn = http.client.HTTPSConnection(WEB, timeout=8, context=self.server.public_ca)
        try:
            # 공개 웹에는 회원 입력값과 임의 쿼리를 보내지 않는다.
            path = self.path if api else url.path
            if url.path == "/auth":
                path += "?mode=login&returnTo=%2Fproposals"
            size = int(self.headers.get("Content-Length", "0"))
            if size > 2048 or (size and not api):
                self.send_error(400)
                return
            headers = outbound(self.headers, api)
            conn.request(self.command, path, body=self.rfile.read(size) if size else None, headers=headers)
            response = conn.getresponse()
            if host == WEB and not (response.getheader("x-vercel-id") or response.getheader("Server") == "Vercel"):
                self.send_error(502)
                return
            body = response.read()
            self.send_response(response.status)
            for key, value in response.getheaders():
                if key.lower() in {"content-type", "content-encoding", "cache-control", "vary"} or (
                        api and key.lower() == "set-cookie"):
                    self.send_header(key, value)
            self.send_header("X-Robots-Tag", "noindex, nofollow")
            self.send_header("Content-Security-Policy",
                             "default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; form-action 'self'")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except (OSError, http.client.HTTPException):
            self.close_connection = True
        finally:
            conn.close()

    do_POST = do_GET


def journey(browser, site, role):
    """한 회원의 로그인부터 실제로 보이는 업무 데이터까지 측정한다. 원문은 출력하지 않는다."""
    results = {}
    step = "auth"
    context = browser.new_context(locale="ko-KR", timezone_id="Asia/Seoul", service_workers="block")
    with ThreadingHTTPServer(("127.0.0.1", 0), Relay) as server:
        server.site = site
        server.ca = ssl.create_default_context(cafile="/run/baton-load-ca.crt")
        server.public_ca = ssl.create_default_context()
        origin = "http://127.0.0.1:" + str(server.server_port)
        Thread(target=server.serve_forever, daemon=True).start()
        page = context.new_page()
        page.set_default_timeout(10000)
        owner = role == "owner"
        badge = "TC-" if owner else "AC-"
        seen = set()

        def observe(response):
            """측정한 화면이 200 JSON으로 받은 실제 API의 경로만 기억한다."""
            if (response.url.startswith(origin + "/api/v1/") and response.status == 200
                    and "application/json" in response.headers.get("content-type", "")):
                seen.add(urlsplit(response.url).path)

        page.on("response", observe)
        try:
            start = time.monotonic()
            page.goto(origin + "/auth?mode=login&returnTo=%2Fproposals", wait_until="domcontentloaded")
            page.locator('input[type="email"]').wait_for()
            results[step] = round((time.monotonic() - start) * 1000)
            # 첫 화면 표시 시간에는 포함하지 않는다. 로그인 제출 전에 스크립트도 준비되어야 한다.
            page.wait_for_load_state("load")
            page.locator('input[type="email"]').fill("load1@example.test" if owner else "load2@example.test")
            page.locator('input[type="password"]').fill("baton-local-only")
            sequence = [
                ("login_to_recommendations", "", "/recommendations", badge + "700001"),
                ("jobs", "/owner", "/job-requests", "가상 수학 공고 700001") if owner else
                ("profile", "/instructor/profile", "/instructors/me/profile", None),
                ("match", "/matches/" + MATCH, "/recommendations/" + MATCH, badge + "700001"),
                ("interviews", "/interviews", "/interviews", badge + "701001"),
                ("recommendations_return", "/proposals", "/recommendations", badge + "700001"),
            ]
            for step, path, api, text in sequence:
                seen.clear()
                start = time.monotonic()
                if path:
                    page.goto(origin + path, wait_until="domcontentloaded")
                else:
                    page.locator('button[type="submit"]').filter(has_text="로그인").click()
                if text:
                    page.get_by_text(text, exact=False).first.wait_for(state="visible")
                else:
                    field = page.get_by_label("강의 경력 (개월)", exact=True)
                    field.wait_for(state="visible")
                    if field.input_value() != "36":
                        raise ValueError("profile")
                if "/api/v1" + api not in seen or "/api/v1/auth/me" not in seen:
                    raise ValueError("data")
                results[step] = round((time.monotonic() - start) * 1000)
                time.sleep(1)
        except Exception as error:
            results["incomplete"] = step + ":" + type(error).__name__
            # 어느 단계에서 멈췄는지 구별하되 URL, 쿠키, 화면 본문은 수집하지 않는다.
            results["member_checked"] = "/api/v1/auth/me" in seen
            results["data_received"] = any(path not in {
                "/api/v1/auth/me", "/api/v1/auth/csrf", "/api/v1/auth/login"
            } for path in seen)
        finally:
            context.close()
            server.shutdown()
    return results


def main():
    """동시 접속이나 자동 재시도 없이 두 역할의 순서를 교차한다."""
    if not Path("/run/baton-load-runner").is_file() or not Path("/run/baton-load-ca.crt").is_file():
        raise SystemExit("격리 시험 실행기가 필요합니다.")
    from playwright.sync_api import sync_playwright
    with sync_playwright() as app:
        browser = app.chromium.launch()
        for role, sites in (("owner", (WEB, PRIVATE)), ("instructor", (PRIVATE, WEB))):
            for site in sites:
                print(json.dumps({"site": site, "role": role, "ms": journey(browser, site, role)}), flush=True)
        browser.close()


if __name__ == "__main__":
    main()
