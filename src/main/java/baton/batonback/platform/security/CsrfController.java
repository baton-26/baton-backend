package baton.batonback.platform.security;

import java.util.Map;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 웹 클라이언트가 변경 요청에 사용할 마스킹된 CSRF 값을 제공한다. */
@RestController
class CsrfController {

    /** 원본 토큰은 호스트 전용 HttpOnly 쿠키에만 둔다. */
    @GetMapping("/api/v1/auth/csrf")
    Map<String, String> csrf(CsrfToken token) {
        return Map.of("header", token.getHeaderName(), "token", token.getToken());
    }
}
