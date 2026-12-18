package baton.batonback.account.web;

import baton.batonback.account.application.command.EmailVerificationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** 로그인 전에 이메일을 확인하거나 인증 메일을 다시 받는 API다. */
@RestController
@RequestMapping("/api/v1/email-verifications")
class EmailVerificationController {

    private final EmailVerificationService verification;

    /** 인증 완료와 재발송을 처리하는 서비스를 받는다. */
    EmailVerificationController(EmailVerificationService verification) {
        this.verification = verification;
    }

    /** 인증 링크를 한 번 소비한다. 완료 후 로그인 쿠키나 토큰은 발급하지 않는다. */
    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirm(@Valid @RequestBody ConfirmRequest request) {
        verification.confirm(request.challengeId(), request.token());
    }

    /** 형식이 올바르면 가입·인증 여부와 제한 초과를 구분하지 않고 같은 응답을 보낸다. */
    @PostMapping("/resend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resend(@Valid @RequestBody ResendRequest request) {
        verification.resend(request.email());
    }

    /** 인증 메일에 담긴 요청 ID와 일회성 토큰을 받는다. */
    record ConfirmRequest(
            @NotNull(message = "인증 요청 ID가 필요합니다.") UUID challengeId,
            @NotBlank(message = "인증 토큰이 필요합니다.") String token) {

        /** 로그에 링크 정보가 남지 않게 한다. */
        @Override
        public String toString() {
            return "ConfirmRequest[가림]";
        }
    }

    /** 재발송을 요청할 로그인 이메일이다. */
    record ResendRequest(@NotBlank(message = "이메일을 입력해 주세요.") String email) {

        /** 로그에 이메일이 남지 않게 한다. */
        @Override
        public String toString() {
            return "ResendRequest[가림]";
        }
    }
}
