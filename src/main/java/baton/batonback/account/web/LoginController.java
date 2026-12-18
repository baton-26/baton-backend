package baton.batonback.account.web;

import baton.batonback.account.application.command.LoginService;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.platform.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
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
