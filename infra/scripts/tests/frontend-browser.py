"""격리된 HTTPS의 원장 화면에서 배포 경계를 넘는 실제 입력·저장·조회 한 건을 검증한다."""
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright

ORIGIN = "https://www.baton26.kr"
TITLE = "전환 시험 수학 강사"


def check(condition, message):
    """브라우저의 요청 본문이나 인증 값을 출력하지 않고 실패 지점을 알린다."""
    if not condition:
        raise RuntimeError(message)


def verify_version(response, version):
    """Next가 초기화하면서 속성을 지우므로 브라우저가 받은 최초 HTML 본문에서 확인한다."""
    check(response.status == 200 and f'data-dpl-id="{version}"' in response.text(), "문서 버전 불일치")


def check_assets(paths, root, first, port):
    """별도 HTTP 클라이언트에 브라우저의 DNS 설정이 전파되지 않으므로 연결을 로컬 포트로 고정한다."""
    current = set((root / "current-files").read_text().splitlines())
    exclusive = 0
    for path in sorted(paths):
        check(re.fullmatch(r"/_next/static/[A-Za-z0-9/_%.~-]+", path), "잘못된 정적 경로")
        result = subprocess.run([
            "curl", "-q", "--noproxy", "*", "--connect-to", f"::127.0.0.1:{port}", "-sS",
            "--max-time", "5", "-o", "/dev/null", "-w", "%{http_code} %{size_download}",
            ORIGIN + path + "?dpl=" + first,
        ], capture_output=True, text=True, check=True)
        status, size = result.stdout.split()
        check(status == "200" and int(size) > 0, f"이전 정적 파일 확인 실패 {status}")
        exclusive += path not in current
    check(exclusive > 0, "이전 버전에만 있는 파일이 없음")
    return exclusive


def exercise(browser, root, first, second, port):
    """새로고침 없이 기존 화면에서 작성하고 같은 세션의 새 화면으로 결과를 확인한다."""
    context = browser.new_context(locale="ko-KR", timezone_id="Asia/Seoul", service_workers="block")
    context.set_default_timeout(15000)
    context.route("**/*", lambda route: route.continue_() if route.request.url.startswith(ORIGIN + "/")
                  else route.abort())
    errors, writes, assets = [], [], set()

    def observe(response):
        """상태 코드와 정적 파일 경로만 집계한다. 회원 정보나 쿼리를 기록하지 않는다."""
        url = urlsplit(response.url)
        if url.path == "/api/v1/job-requests" and response.request.method == "POST":
            writes.append(response.status)
        if url.path.startswith("/_next/static/") and url.query == "dpl=" + first:
            assets.add(url.path)
        if response.status >= 500 or (url.path.startswith("/_next/static/") and response.status >= 400):
            errors.append(response.status)

    context.on("response", observe)
    context.on("page", lambda page: page.on("pageerror", lambda _: errors.append("pageerror")))
    old = context.new_page()
    login = old.goto(ORIGIN + "/auth?mode=login&returnTo=%2Fowner%2Fjobs%2Fnew")
    check(login.server_addr() == {"ipAddress": "127.0.0.1", "port": port}, "로컬 접속 확인 실패")
    verify_version(login, first)
    old.locator('input[type="email"]').fill("owner@example.test")
    old.locator('input[type="password"]').fill("baton-local-only")
    old.locator('button[type="submit"]').filter(has_text="로그인").click()
    old.wait_for_url(ORIGIN + "/owner/jobs/new")
    field = old.get_by_role("textbox", name="구인 제목")
    field.fill(TITLE)
    expect(old.get_by_text(TITLE, exact=True).first).to_be_visible()
    before = set(assets)
    check(all(any(p.endswith(ext) for p in before) for ext in (".js", ".css")), "기존 화면 파일 누락")
    (root / "browser-ready").touch()
    deadline = time.monotonic() + 150
    while not (root / "switched").is_file():
        check(time.monotonic() < deadline, "프론트 전환 대기 시간 초과")
        old.wait_for_timeout(200)
    expect(old.locator(f'script[src$="?dpl={first}"]').first).to_be_attached()
    expect(field).to_have_value(TITLE)
    fresh = context.new_page()
    verify_version(fresh.goto(ORIGIN + "/owner"), second)
    # 브라우저 캐시로 우연히 성공하지 않게 전환 전의 파일들을 모두 HTTPS로 다시 요청한다.
    # 그 중 직전 빌드에서만 제공하는 파일이 하나 이상 있어야 의미 있는 비교다.
    exclusive = check_assets(before, root, first, port)
    old.get_by_role("button", name="임시 저장", exact=True).click()
    old.wait_for_url(re.compile(r"/owner/jobs/[a-f0-9-]{36}$"))
    expect(old.get_by_role("textbox", name="구인 제목")).to_have_value(TITLE)
    expect(old.locator(f'script[src$="?dpl={first}"]').first).to_be_attached()
    verify_version(fresh.reload(), second)
    expect(fresh.get_by_text(TITLE, exact=False).first).to_be_visible()
    fresh.get_by_text(TITLE, exact=False).first.click()
    fresh.wait_for_url(re.compile(r"/owner/jobs/[a-f0-9-]{36}$"))
    expect(fresh.get_by_role("textbox", name="구인 제목")).to_have_value(TITLE)
    fresh.go_back()
    fresh.wait_for_url(ORIGIN + "/owner")
    expect(fresh.get_by_text(TITLE, exact=False).first).to_be_visible()
    verify_version(old.reload(), second)
    expect(old.get_by_role("textbox", name="구인 제목")).to_have_value(TITLE)
    check(writes == [201] and not errors, f"저장 상태 {writes}, 오류 {errors[:4]}")
    print(f"Chromium 기존 탭 입력·저장 1회, 새 탭 조회·새로고침, 이전 파일 {len(before)}개 중 전용 {exclusive}개 확인")
    context.close()


def main(directory, port, first, second, pin):
    """테스트 인증서만 예외로 두고 전용 Chromium의 목적지를 로컬 프록시에 고정한다."""
    root = Path(directory)
    check(root.parent == Path("/tmp") and root.name.startswith("baton-https.") and 1024 < int(port) < 65536,
          "로컬 TLS 시험 경로가 필요합니다.")
    with sync_playwright() as app:
        browser = app.chromium.launch(args=[
            "--disable-background-networking", "--no-proxy-server",
            f"--host-resolver-rules=MAP www.baton26.kr 127.0.0.1:{int(port)}, MAP * ~NOTFOUND",
            "--ignore-certificate-errors-spki-list=" + pin,
        ])
        try:
            exercise(browser, root, first, second, int(port))
        finally:
            browser.close()


if __name__ == "__main__":
    main(*sys.argv[1:])
