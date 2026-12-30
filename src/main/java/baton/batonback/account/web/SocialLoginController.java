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
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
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
            @RequestParam MultiValueMap<String, String> query, @RequestHeader HttpHeaders headers,
            HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer");
        SocialLoginService.Result result;
        try {
            result = service.finish(provider, browser, single(query, "state"), single(query, "code"),
                    single(query, "error"));
        } catch (BusinessException failure) {
            if (!isPageNavigation(headers)) throw failure;
            // 서비스가 일회용 요청과 브라우저를 확인한 취소만 구분한다. 다른 탭의 쿠키는 건드리지 않는다.
            String location = failure.errorCode() == AccountErrorCode.AUTH_SOCIAL_CANCELLED
                    ? "/auth#action=social-error&reason=cancelled"
                    : "/auth#action=social-error&reason=failed";
            redirect(response, location);
            return;
        }
        String location = switch (result) {
            case SocialLoginService.LoggedIn login -> {
                WebLoginCookies.cookie(response, "social", "", 0);
                WebLoginCookies.write(response, login.grant());
                yield "/auth#action=social-login";
            }
            case SocialLoginService.WithdrawalPending withdrawal -> {
                WebLoginCookies.cookie(response, "social", withdrawal.ticket(),
                        SocialFlowStore.WITHDRAWAL_LIFETIME.toSeconds());
                yield "/auth#action=social-withdrawal";
            }
            case SocialLoginService.SignUpRequired signup -> {
                WebLoginCookies.cookie(response, "social", signup.ticket(), SocialFlowStore.LIFETIME.toSeconds());
                yield "/auth#action=social-signup";
            }
        };
        redirect(response, location);
    }

    /** 응답 형식만 결정한다. 이동 방식이 없는 경우 HTML을 명시한 요청만 화면으로 보낸다. */
    private boolean isPageNavigation(HttpHeaders headers) {
        String mode = headers.getFirst("Sec-Fetch-Mode");
        if (mode != null) return "navigate".equals(mode);
        try {
            return headers.getAccept().stream()
                    .anyMatch(type -> MediaType.TEXT_HTML.equalsTypeAndSubtype(type) && type.getQualityValue() > 0);
        } catch (InvalidMediaTypeException invalid) {
            return false;
        }
    }

    /** 바톤이 정한 상대 주소만 사용하며 요청의 쿼리 문자열을 넘기지 않는다. */
    private void redirect(HttpServletResponse response, String location) {
        response.setHeader(HttpHeaders.LOCATION, location);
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
