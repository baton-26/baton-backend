package baton.batonback.account.web;

import baton.batonback.account.application.command.LoginService;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.platform.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/** 이메일과 소셜 로그인이 같은 쿠키 정책을 사용하고 웹 응답 본문에는 토큰을 담지 않는다. */
final class WebLoginCookies {

    /** 쿠키 응답을 만드는 정적 도구다. */
    private WebLoginCookies() {}

    /** 접근 토큰 만료 후에도 갱신할 수 있도록 두 쿠키에 같은 기기 수명을 적용한다. */
    static CurrentUser write(HttpServletResponse response, LoginService.Grant grant) {
        if (grant.mode() == Mode.APP) {
            throw new IllegalArgumentException("앱 토큰을 브라우저에 저장할 수 없습니다.");
        }
        long age = grant.mode() == Mode.SESSION ? -1 : grant.seconds();
        cookie(response, "access", grant.access(), age);
        cookie(response, "refresh", grant.refresh(), age);
        return grant.user();
    }

    /** 탈퇴 또는 로그아웃이 성공한 뒤 두 쿠키를 함께 만료시킨다. */
    static void clear(HttpServletResponse response) {
        cookie(response, "access", "", 0);
        cookie(response, "refresh", "", 0);
    }

    /** 하위 호스트의 쿠키 덮어쓰기를 막고 HTTPS에서만 전달한다. */
    static void cookie(HttpServletResponse response, String name, String value, long seconds) {
        var cookie = ResponseCookie.from("__Host-baton-" + name, value).httpOnly(true)
                .secure(true).path("/").sameSite("Lax").maxAge(seconds).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
