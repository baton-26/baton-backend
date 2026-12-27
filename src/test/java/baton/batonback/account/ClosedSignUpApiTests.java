package baton.batonback.account;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.VerificationMailPort;
import baton.batonback.account.domain.account.AccountRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입을 따로 열지 않은 기본 설정에서 공개 API와 기존 회원의 인증 경로를 검증한다. */
class ClosedSignUpApiTests extends AuthenticatedApiSupport {

    @MockitoBean
    private VerificationMailPort mail;

    @MockitoSpyBean
    private AccountRepository accounts;

    /** 개발용 제공자나 운영 키가 없는 기본 구성에서 소셜 인증을 활성화하지 않는다. */
    @Test
    void noSocialProviderEnabledByDefault() throws Exception {
        for (String provider : java.util.List.of("google", "kakao", "naver")) {
            mvc.perform(get("/api/v1/auth/social/" + provider + "/callback"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("AUTH_SOCIAL_UNAVAILABLE"));
        }
    }

    /** 가입 화면을 거치지 않아도 이메일 중복 확인, 회원 저장, 인증 메일 발송이 모두 차단된다. */
    @Test
    void rejectsBothNewAndRegisteredEmailsBeforeLookup() throws Exception {
        String registered = address(member("OWNER"));
        var before = signUpCounts();

        expectClosed(address(UUID.randomUUID()), "INSTRUCTOR");
        expectClosed(registered, "OWNER");

        verify(accounts, never()).existsByLoginEmail(any());
        assertThat(signUpCounts()).isEqualTo(before);
        verifyNoInteractions(mail);
    }

    /** 중단 전에 가입해 아직 인증하지 못한 회원도 링크를 다시 받아 인증하고 로그인할 수 있다. */
    @Test
    void existingMemberCanResendAndVerifyEmail() throws Exception {
        UUID id = member("INSTRUCTOR");
        db.update("update account set email_verified_at = null where id = ?", id);
        db.update("update auth_identity set verified_at = null where account_id = ?", id);

        mvc.perform(post("/api/v1/email-verifications/resend").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s"}
                                """.formatted(address(id))))
                .andExpect(status().isNoContent());
        var sent = ArgumentCaptor.forClass(EmailVerificationMail.class);
        verify(mail).sendEmailVerification(sent.capture());
        var link = sent.getValue();
        mvc.perform(post("/api/v1/email-verifications/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"challengeId":"%s","token":"%s"}
                                """.formatted(link.challengeId(), link.secret().value())))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
    }

    /** 입력값과 약관은 올바르므로 가입 중단 이외의 이유로 거절되면 실패한다. */
    private void expectClosed(String email, String role) throws Exception {
        mvc.perform(post("/api/v1/accounts").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"%s","password":"%s","role":"%s","agreedTerms":[
                          {"type":"SERVICE_TERMS","version":"0.1"},{"type":"PRIVACY_POLICY","version":"0.1"}]}
                        """.formatted(email, PASSWORD, role)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SIGNUP_DISABLED"))
                .andExpect(jsonPath("$.instance").value("/api/v1/accounts"))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    /** 가입 트랜잭션에서 쓰는 네 테이블의 행 수를 한 번에 비교한다. */
    private Map<String, Object> signUpCounts() {
        return db.queryForMap("""
                select (select count(*) from account) as accounts,
                       (select count(*) from auth_identity) as identities,
                       (select count(*) from terms_acceptance) as terms,
                       (select count(*) from auth_challenge) as challenges
                """);
    }
}
