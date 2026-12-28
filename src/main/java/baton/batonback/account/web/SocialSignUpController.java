package baton.batonback.account.web;

import baton.batonback.account.application.command.SocialSignUpService;
import baton.batonback.account.domain.terms.TermsSelection;
import baton.batonback.account.web.SignUpRequest.Terms;
import baton.batonback.platform.CurrentUser;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 인증한 브라우저의 임시 쿠키를 사용해 원장 또는 강사 가입을 완료한다. */
@RestController
@RequiredArgsConstructor
class SocialSignUpController {

    private final SocialSignUpService signUps;

    /** 제공자 식별자와 이메일은 서버의 임시 정보에서만 가져온다. */
    record Request(@NotBlank(message = "역할을 선택해 주세요.") String role,
            @NotNull(message = "약관 동의가 필요합니다.")
            List<@NotNull(message = "약관 항목이 비어 있습니다.") @Valid Terms> agreedTerms) {

        /** 검증한 약관 요청을 이메일 가입과 같은 도메인 입력으로 변환한다. */
        List<TermsSelection> selections() {
            return agreedTerms.stream().map(item -> new TermsSelection(item.type(), item.version())).toList();
        }

        /** 로그인 수단, 인증 여부, 주소 등을 요청 본문에서 지정하지 못하게 한다. */
        @JsonAnySetter
        public void unsupported(String name, Object value) {
            throw new IllegalArgumentException("지원하지 않는 소셜 가입 항목입니다.");
        }
    }

    /** 가입과 로그인 모두 성공한 뒤 임시 쿠키를 지우고 웹 인증 쿠키와 현재 회원을 전달한다. */
    @PostMapping("/api/v1/accounts/social")
    @ResponseStatus(HttpStatus.CREATED)
    CurrentUser signUp(@CookieValue(value = SocialLoginController.COOKIE, required = false) String ticket,
            @Valid @RequestBody Request request, HttpServletResponse response) {
        var grant = signUps.signUp(ticket, request.role(), request.selections());
        WebLoginCookies.cookie(response, "social", "", 0);
        return WebLoginCookies.write(response, grant);
    }
}
