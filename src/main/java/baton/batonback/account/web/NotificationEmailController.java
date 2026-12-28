package baton.batonback.account.web;

import baton.batonback.account.application.command.NotificationEmailService;
import baton.batonback.platform.CurrentUser;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 소셜 회원의 알림 주소만 관리한다. 인증 링크만으로 로그인하거나 다른 회원의 주소를 바꿀 수 없다. */
@RestController
@RequestMapping("/api/v1/accounts/me/notification-email")
@RequiredArgsConstructor
class NotificationEmailController {

    private final NotificationEmailService service;

    /** 로그인한 회원의 현재 주소만 반환한다. */
    @GetMapping
    NotificationEmailService.Status get(@AuthenticationPrincipal CurrentUser user) {
        return service.get(user);
    }

    /** 발송 횟수와 수신 주소의 가입 여부를 공개하지 않는다. */
    @PostMapping("/verifications")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void request(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Address address) {
        service.request(user, address.email());
    }

    /** 본인 계정으로 인증한 요청만 완료하고 새로운 토큰을 발급하지 않는다. */
    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirm(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Confirmation confirmation) {
        service.confirm(user, confirmation.challengeId(), confirmation.token());
    }

    /** 대상 이메일 한 개만 받는다. */
    record Address(@NotBlank @Email String email) {
        /** 회원이나 확인 상태를 요청자가 지정할 수 없다. */
        @JsonAnySetter
        public void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("지원하지 않는 주소 항목입니다.");
        }

        /** 주소를 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "Address[가림]";
        }
    }

    /** 발송된 링크로 보낸 값만 받는다. */
    record Confirmation(@NotNull UUID challengeId, @NotBlank String token) {
        /** 확인 시점에 수신 주소나 회원을 바꿀 수 없다. */
        @JsonAnySetter
        public void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("지원하지 않는 인증 항목입니다.");
        }

        /** 링크를 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "Confirmation[가림]";
        }
    }
}
