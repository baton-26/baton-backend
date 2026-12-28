package baton.batonback.account.infrastructure.module;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.bean.override.convention.TestBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 구글 로그인은 검증된 ID 토큰만으로 회원과 알림 수신 자격을 확인한다. */
@SpringBootTest(properties = {"BATON_GOOGLE_ENABLED=true", "baton.signup.enabled=true"})
class GoogleLoginApiTests extends OidcWithdrawalSupport {

    private static final LocalOidcProvider GOOGLE = new LocalOidcProvider("google");

    @TestBean(name = "googleRegistration", methodName = "localRegistration", enforceOverride = true)
    private ClientRegistration registration;

    /** 공통 브라우저 검사를 구글에 적용한다. */
    GoogleLoginApiTests() {
        super(GOOGLE);
    }

    /** 실제 구글 설정에서 서버 간 통신 주소만 로컬로 바꾼다. */
    static ClientRegistration localRegistration() throws Exception {
        return GOOGLE.start(new GoogleLoginConfiguration().googleRegistration("test-client", "test-only"));
    }

    /** 구글에 대응하는 모의 서버만 정리한다. */
    @AfterAll
    static void closeProvider() {
        GOOGLE.close();
    }

    /** 이메일이 같은 계정은 합치지 않고, 다음 구글 인증에서 이메일이 빠져도 같은 회원을 찾는다. */
    @Test
    void signsUpAndLogsInBySubjectWithPkce() throws Exception {
        UUID existing = member("OWNER");
        String subject = UUID.randomUUID().toString();
        var first = begin();
        UUID id = register(first, claims(first, subject).claim("email", address(existing)).claim("email_verified", true));
        assertThat(id).isNotEqualTo(existing);
        assertThat(contacts.canReceiveNotice(id)).isTrue();
        checkProof(first);

        var second = begin();
        var result = mvc.perform(callback(second, claims(second, subject), provider.key)).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-login")).andReturn().getResponse();
        mvc.perform(get("/api/v1/auth/me").cookie(result.getCookie(ACCESS)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()));
        assertThat(result.getCookie("__Host-baton-refresh").getSecure()).isTrue();
        assertThat(db.queryForObject("select count(*) from auth_identity where provider='GOOGLE' and provider_subject=?",
                Integer.class, subject)).isOne();
    }

    /** 주소나 소유 확인이 빠져도 가입할 수 있지만 알림 주소로 쓸 수 없다. */
    @ParameterizedTest
    @ValueSource(strings = {"no-email-claims", "no-address", "unverified", "no-verification"})
    void acceptsOptionalEmailWithoutGrantingDelivery(String variant) throws Exception {
        var attempt = begin();
        var claims = claims(attempt, UUID.randomUUID().toString());
        switch (variant) {
            case "no-email-claims" -> { /* 구글이 선택 정보 두 항목을 모두 생략한다. */ }
            case "no-address" -> claims.claim("email_verified", true);
            case "unverified" -> claims.claim("email", "example@example.invalid").claim("email_verified", false);
            case "no-verification" -> claims.claim("email", "example@example.invalid");
            default -> throw new AssertionError(variant);
        }
        assertThat(contacts.canReceiveNotice(register(attempt, claims))).isFalse();
    }
}
