package baton.batonback.account;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.application.command.PasswordResetService;
import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.account.application.port.VerificationMailPort;
import baton.batonback.account.domain.challenge.ChallengePurpose;
import baton.batonback.shared.BusinessException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 일회성 링크 소비와 기기별 자격 버전이 같은 DB 변경에 묶이는지 확인한다. */
class PasswordResetTests extends AuthenticatedApiSupport {

    @Autowired private PasswordResetService resets;
    @MockitoBean private VerificationMailPort mail;

    /** 존재하지 않는 회원도 같은 상태 코드로 응답한다. */
    @Test
    void noAccountDisclosure() throws Exception {
        mvc.perform(post("/api/v1/password-resets").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"unknown@example.invalid\"}")).andExpect(status().isAccepted());
        verifyNoInteractions(mail);
    }

    /** 틀린 토큰으로는 변경하지 않고 성공하면 다른 링크와 이전 로그인을 모두 거절한다. */
    @Test
    void oneSuccessfulResetInvalidatesEveryOldDevice() throws Exception {
        UUID id = member("INSTRUCTOR");
        var app = service.login(address(id), PASSWORD, Mode.APP);
        var web = service.login(address(id), PASSWORD, Mode.REMEMBERED);
        resets.request(address(id));
        resets.request(address(id));
        var captured = ArgumentCaptor.forClass(EmailVerificationMail.class);
        verify(mail).sendEmailVerification(captured.capture());
        var link = captured.getValue();
        assertThat(link.purpose()).isEqualTo(ChallengePurpose.PASSWORD_RESET);
        assertThatThrownBy(() -> resets.confirm(link.challengeId(), "incorrect", "new-password"))
                .isInstanceOf(BusinessException.class);
        assertThat(service.verify(app.access(), true).id()).isEqualTo(id);
        db.update("""
                insert into auth_challenge(id, account_id, identity_id, purpose, target, secret_digest,
                    failed_attempts, created_at, expires_at)
                select ?, account_id, identity_id, purpose, target, secret_digest, 0, created_at, expires_at
                from auth_challenge where id=?
                """, UUID.randomUUID(), link.challengeId());
        mvc.perform(post("/api/v1/password-resets/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"challengeId":"%s","token":"%s","password":"new-password"}
                                """.formatted(link.challengeId(), link.secret().value())))
                .andExpect(status().isNoContent());
        assertThat(db.queryForObject("""
                select count(*) from auth_challenge where account_id=? and invalidated_at is not null
                """, Integer.class, id)).isEqualTo(1);
        assertThatThrownBy(() -> resets.confirm(link.challengeId(), link.secret().value(), PASSWORD))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.verify(app.access(), true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.refresh(web.refresh(), false)).isInstanceOf(BusinessException.class);
        assertThat(service.login(address(id), "new-password", Mode.APP).user().id()).isEqualTo(id);
    }
}
