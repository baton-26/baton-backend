package baton.batonback.account.web;

import baton.batonback.account.application.command.SocialWithdrawalService;
import baton.batonback.account.application.port.SocialFlowStore;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** 웹 로그인과 CSRF를 확인한 소셜 회원만 탈퇴 확인을 시작하고 완료할 수 있다. */
@RestController
@RequestMapping("/api/v1/accounts/me/withdraw/social")
@RequiredArgsConstructor
class SocialWithdrawalController {

    private final SocialWithdrawalService service;

    /** 계정과 제공자를 변경할 수 없도록 빈 본문 또는 빈 객체만 받는다. */
    @PostMapping("/start")
    SocialLoginController.Redirect start(@AuthenticationPrincipal CurrentUser user,
            @CookieValue(value = "__Host-baton-access", required = false) String access,
            @RequestBody(required = false) JsonNode input, HttpServletResponse response) {
        if (input != null && (!input.isObject() || !input.isEmpty())) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        var start = service.start(user, access);
        WebLoginCookies.cookie(response, "social", start.browser(), SocialFlowStore.LIFETIME.toSeconds());
        return new SocialLoginController.Redirect(start.location());
    }

    /** 문자나 숫자가 실제 동의로 변환되지 않도록 JSON 불리언만 해석한다. */
    record Confirmation(JsonNode confirmed) {
        /** 본문으로 탈퇴 대상이나 인증 정보를 덮어쓸 수 없다. */
        @JsonAnySetter
        public void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("지원하지 않는 탈퇴 항목입니다.");
        }
    }

    /** 탈퇴를 커밋한 경우에만 본인 확인 쿠키와 기존 로그인 쿠키를 만료시킨다. */
    @PostMapping("/confirm")
    SocialWithdrawalService.Result confirm(@AuthenticationPrincipal CurrentUser user,
            @CookieValue(value = "__Host-baton-access", required = false) String access,
            @CookieValue(value = SocialLoginController.COOKIE, required = false) String ticket,
            @RequestBody Confirmation input, HttpServletResponse response) {
        var confirmed = input.confirmed();
        var result = service.confirm(user, access, ticket,
                confirmed != null && confirmed.isBoolean() && confirmed.asBoolean());
        WebLoginCookies.clear(response);
        WebLoginCookies.cookie(response, "social", "", 0);
        return result;
    }
}
