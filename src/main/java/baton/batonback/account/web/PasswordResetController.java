package baton.batonback.account.web;

import baton.batonback.account.application.command.PasswordResetService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 링크 방문만으로 비밀번호가 바뀌지 않도록 요청과 완료를 POST로 분리한다. */
@RestController
@RequiredArgsConstructor
class PasswordResetController {

    private final PasswordResetService resets;

    /** 발송 여부에 관계없이 동일한 응답을 보낸다. */
    @PostMapping("/api/v1/password-resets")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void request(@RequestBody Request body) {
        resets.request(body.email());
    }

    /** 회원이 직접 고른 새 비밀번호로만 재설정한다. */
    @PostMapping("/api/v1/password-resets/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirm(@Valid @RequestBody Confirmation body) {
        resets.confirm(body.challengeId(), body.token(), body.password());
    }

    /** 이메일 주소를 로그에 남기지 않는다. */
    record Request(String email) {

        /** 주소를 가린다. */
        @Override
        public String toString() {
            return "Request[가림]";
        }
    }

    /** 링크의 확인 값과 새 비밀번호다. */
    record Confirmation(@NotNull UUID challengeId, @NotBlank String token, String password) {

        /** 요청 원문을 가린다. */
        @Override
        public String toString() {
            return "Confirmation[가림]";
        }
    }
}
