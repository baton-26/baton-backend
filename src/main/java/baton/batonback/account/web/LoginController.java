package baton.batonback.account.web;

import baton.batonback.account.application.command.LoginService;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.platform.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 브라우저에는 쿠키만 전달하고 앱에는 본문으로만 토큰을 전달한다. */
@RestController
@RequiredArgsConstructor
class LoginController {

    private final LoginService service;

    /** 로그인 자체도 CSRF 검사를 거친다. */
    @PostMapping("/api/v1/auth/login")
    CurrentUser login(@RequestBody Credentials input, HttpServletResponse response) {
        var mode = Boolean.TRUE.equals(input.rememberMe()) ? Mode.REMEMBERED : Mode.SESSION;
        return cookies(response, service.login(input.email(), input.password(), mode));
    }

    /** 앱의 토큰이 브라우저 세션을 자동으로 바꾸지 않게 분리한다. */
    @PostMapping("/api/v1/app/auth/login")
    AppTokens appLogin(@RequestBody Credentials input) {
        return new AppTokens(service.login(input.email(), input.password(), Mode.APP));
    }

    /** 웹의 갱신 요청에서는 기존 쿠키만 받는다. 실패 시 새 쿠키를 덮어쓰지 않는다. */
    @PostMapping("/api/v1/auth/refresh")
    CurrentUser renew(@CookieValue(value = "__Host-baton-refresh", required = false) String token,
            HttpServletResponse response) {
        return cookies(response, service.refresh(token, false));
    }

    /** 앱 갱신 값은 브라우저 쿠키에서 읽지 않는다. */
    @PostMapping("/api/v1/app/auth/refresh")
    AppTokens renewApp(@RequestBody Refresh input) {
        return new AppTokens(service.refresh(input.refreshToken(), true));
    }

    /** Redis 삭제가 성공한 경우에만 브라우저의 두 쿠키를 지운다. */
    @PostMapping("/api/v1/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@CookieValue(value = "__Host-baton-access") String access, HttpServletResponse response) {
        service.logout(access, false);
        cookie(response, "access", "", 0);
        cookie(response, "refresh", "", 0);
    }

    /** 앱도 서명된 토큰으로 지정된 자신의 기기만 종료한다. */
    @PostMapping("/api/v1/app/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logoutApp(@RequestHeader("Authorization") String header) {
        service.logout(header.startsWith("Bearer ") ? header.substring(7) : "", true);
    }

    /** 갱신용 토큰을 요청 로그에 출력하지 않는다. */
    record Refresh(String refreshToken) {

        /** 토큰을 가린다. */
        @Override
        public String toString() {
            return "Refresh[가림]";
        }
    }

    /** 클라이언트가 화면 복원에 필요한 현재 역할을 확인한다. */
    @GetMapping("/api/v1/auth/me")
    CurrentUser me(@AuthenticationPrincipal CurrentUser user) {
        return user;
    }

    /** access 만료 후에도 재발급을 요청할 수 있게 두 쿠키를 같은 기기 수명으로 보관한다. */
    private CurrentUser cookies(HttpServletResponse response, LoginService.Grant grant) {
        long age = grant.mode() == Mode.SESSION ? -1 : grant.seconds();
        cookie(response, "access", grant.access(), age);
        cookie(response, "refresh", grant.refresh(), age);
        return grant.user();
    }

    /** 하위 호스트의 쿠키 덮어쓰기를 막고 HTTPS에서만 전달한다. */
    private void cookie(HttpServletResponse response, String name, String value, long seconds) {
        var cookie = ResponseCookie.from("__Host-baton-" + name, value).httpOnly(true)
                .secure(true).path("/").sameSite("Lax").maxAge(seconds).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    /** 자격 증명이 요청 로그에 출력되지 않게 한다. */
    record Credentials(String email, String password, Boolean rememberMe) {

        /** 비밀번호와 이메일을 가린다. */
        @Override
        public String toString() {
            return "Credentials[가림]";
        }
    }

    /** 앱 전용 발급 결과다. */
    record AppTokens(CurrentUser user, String accessToken, String refreshToken) {

        /** 로그인 결과 중 앱에서 사용할 값만 꺼낸다. */
        AppTokens(LoginService.Grant grant) {
            this(grant.user(), grant.access(), grant.refresh());
        }

        /** 토큰 출력을 막는다. */
        @Override
        public String toString() {
            return "AppTokens[가림]";
        }
    }
}
