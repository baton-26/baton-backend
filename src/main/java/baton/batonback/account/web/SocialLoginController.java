package baton.batonback.account.web;

import baton.batonback.account.application.command.SocialLoginService;
import baton.batonback.account.application.port.SocialFlowStore;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.shared.BusinessException;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 웹 소셜 로그인이다. 제공자에게서 돌아오면 정해진 화면에 결과 종류만 전달한다. */
@RestController
@RequestMapping("/api/v1/auth/social/{provider}")
@RequiredArgsConstructor
class SocialLoginController {

    static final String COOKIE = "__Host-baton-social";
    private final SocialLoginService service;

    /** 요청값으로 임의의 외부 복귀 주소나 신원을 지정할 수 없다. */
    record StartRequest(Boolean rememberMe) {
        /** 허용한 선택 항목 외의 값은 거절한다. */
        @JsonAnySetter
        public void unsupported(String name, Object value) {
            throw new IllegalArgumentException("지원하지 않는 로그인 항목입니다.");
        }
    }

    /** 브라우저가 이동할 제공자 인증 화면이다. */
    record Redirect(URI authorizationUrl) {
        /** state가 포함된 주소는 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "Redirect[가림]";
        }
    }

    /** POST의 CSRF 검증을 통과하면 브라우저 전용 일회성 쿠키를 설정한다. */
    @PostMapping("/start")
    Redirect start(@PathVariable String provider, @RequestBody StartRequest input, HttpServletResponse response) {
        var start = service.start(provider, Boolean.TRUE.equals(input.rememberMe()));
        WebLoginCookies.cookie(response, "social", start.browser(), SocialFlowStore.LIFETIME.toSeconds());
        return new Redirect(start.location());
    }

    /** 로그인·가입·탈퇴 확인의 결과 종류만 화면에 전달한다. 코드와 state는 이동 주소에 넣지 않는다. */
    @GetMapping("/callback")
    void callback(@PathVariable String provider, @CookieValue(value = COOKIE, required = false) String browser,
            @RequestParam MultiValueMap<String, String> query, HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer");
        var result = service.finish(provider, browser, single(query, "state"), single(query, "code"),
                single(query, "error"));
        switch (result) {
            case SocialLoginService.LoggedIn login -> {
                WebLoginCookies.cookie(response, "social", "", 0);
                WebLoginCookies.write(response, login.grant());
                response.setHeader(HttpHeaders.LOCATION, "/auth#action=social-login");
            }
            case SocialLoginService.WithdrawalPending withdrawal -> {
                WebLoginCookies.cookie(response, "social", withdrawal.ticket(),
                        SocialFlowStore.WITHDRAWAL_LIFETIME.toSeconds());
                response.setHeader(HttpHeaders.LOCATION, "/auth#action=social-withdrawal");
            }
            case SocialLoginService.SignUpRequired signup -> {
                WebLoginCookies.cookie(response, "social", signup.ticket(), SocialFlowStore.LIFETIME.toSeconds());
                response.setHeader(HttpHeaders.LOCATION, "/auth#action=social-signup");
            }
        }
        response.setStatus(HttpStatus.SEE_OTHER.value());
    }

    /** 중복된 검증값 중 하나를 임의로 골라 인증하지 않는다. */
    private String single(MultiValueMap<String, String> query, String name) {
        var values = query.get(name);
        if (values == null) return null;
        if (values.size() != 1) throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
        return values.getFirst();
    }
}
