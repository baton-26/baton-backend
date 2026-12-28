package baton.batonback.account.infrastructure.module;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 카카오와 구글을 함께 켠 웹에서 제공자 격리, 계정 생성과 로그인 쿠키를 확인한다. */
@SpringBootTest(properties = {"BATON_KAKAO_ENABLED=true", "BATON_GOOGLE_ENABLED=true", "baton.signup.enabled=true"})
class KakaoLoginApiTests extends OidcWithdrawalSupport {

    private static final LocalOidcProvider KAKAO = new LocalOidcProvider("kakao");
    private static final LocalOidcProvider GOOGLE = new LocalOidcProvider("google");

    @TestBean(name = "kakaoRegistration", methodName = "localKakao", enforceOverride = true)
    private ClientRegistration kakao;
    @TestBean(name = "googleRegistration", methodName = "localGoogle", enforceOverride = true)
    private ClientRegistration google;

    /** 공통 콜백 검증은 카카오를 대상으로 실행한다. */
    KakaoLoginApiTests() {
        super(KAKAO);
    }

    /** 카카오 토큰, 공개 키와 사용자 정보 요청을 로컬 서버에서 처리한다. */
    static ClientRegistration localKakao() throws Exception {
        return KAKAO.start(new KakaoLoginConfiguration().kakaoRegistration("local-kakao", "kakao-test-only"));
    }

    /** 다른 제공자의 콜백이 실수로 호출돼도 외부 통신이 발생하지 않게 한다. */
    static ClientRegistration localGoogle() throws Exception {
        return GOOGLE.start(new GoogleLoginConfiguration().googleRegistration("local-google", "google-test-only"));
    }

    /** 앞선 테스트의 이메일 제공 동의가 다음 인증에 영향을 주지 않게 한다. */
    @BeforeEach
    void clearConsent() {
        provider.grantedScope = "openid";
        provider.userInfo = null;
    }

    /** 클래스에서 생성한 두 모의 서버를 종료한다. */
    @AfterAll
    static void closeProviders() {
        KAKAO.close();
        GOOGLE.close();
    }

    /** 이메일 동의 없이도 가입하고 같은 회원으로 로그인하며 외부 사용자 정보는 조회하지 않는다. */
    @Test
    void authenticatesWithPostAndPkceWithoutEmail() throws Exception {
        int before = provider.infoRequests.get();
        String subject = UUID.randomUUID().toString();
        var first = begin();
        UUID id = register(first, claims(first, subject));
        checkProof(first);
        assertThat(provider.usedBasicAuth).isFalse();
        var form = UriComponentsBuilder.fromUriString("http://localhost/?" + provider.exchangeBody)
                .build().getQueryParams().toSingleValueMap();
        assertThat(form).containsEntry("client_id", "local-kakao").containsEntry("client_secret", "kakao-test-only")
                .containsEntry("grant_type", "authorization_code").containsEntry("code", "local-code");
        assertThat(contacts.canReceiveNotice(id)).isFalse();

        var again = begin();
        var response = mvc.perform(callback(again, claims(again, subject), provider.key))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-login"))
                .andReturn().getResponse();
        assertThat(response.getCookie("__Host-baton-refresh").getSecure()).isTrue();
        mvc.perform(get("/api/v1/auth/me").cookie(response.getCookie(ACCESS)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()));
        assertThat(provider.infoRequests.get()).isEqualTo(before);
    }

    /** 같은 이메일과 다른 제공자의 같은 회원 번호가 있어도 새 카카오 회원으로 가입한다. */
    @Test
    void verifiedEmailDoesNotLinkOtherIdentities() throws Exception {
        UUID emailId = member("OWNER");
        UUID googleId = member("INSTRUCTOR");
        String subject = UUID.randomUUID().toString();
        db.update("update auth_identity set provider='GOOGLE',provider_subject=?,password_hash=null where account_id=?",
                subject, googleId);
        String email = address(emailId);
        provider.userInfo = """
                {"sub":"%s","email":"%s","email_verified":true}
                """.formatted(subject, email);
        var attempt = begin();
        UUID id = register(attempt, claims(attempt, subject).claim("email", email));
        assertThat(id).isNotIn(emailId, googleId);
        assertThat(contacts.canReceiveNotice(id)).isTrue();
        assertThat(db.queryForObject("select email from account where id=?", String.class, id)).isEqualTo(email);
    }

    /** ID 토큰의 주소와 UserInfo의 인증 여부를 조합하거나 가려진 주소를 저장하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"\"email_verified\":true", "\"email\":\"a@example.invalid\"",
            "\"email\":\"ka***@example.invalid\",\"email_verified\":false"})
    void ignoresMissingOrUnverifiedEmail(String fields) throws Exception {
        String subject = UUID.randomUUID().toString();
        provider.userInfo = "{\"sub\":\"" + subject + "\"," + fields + "}";
        var attempt = begin();
        UUID id = register(attempt, claims(attempt, subject).claim("email", "example@example.invalid"));
        assertThat(contacts.canReceiveNotice(id)).isFalse();
        assertThat(db.queryForObject("select email from account where id=?", String.class, id)).isNull();
    }

    /** ID 토큰에 이메일이 없어도 동의 범위에 포함되면 검증된 사용자 정보를 조회한다. */
    @Test
    void readsConsentedEmailFromUserInfoOnly() throws Exception {
        String subject = UUID.randomUUID().toString();
        provider.grantedScope = "openid account_email";
        provider.userInfo = """
                {"sub":"%s","email":"consented@example.invalid","email_verified":true}
                """.formatted(subject);
        var attempt = begin();
        UUID id = register(attempt, claims(attempt, subject));
        assertThat(contacts.canReceiveNotice(id)).isTrue();
        assertThat(db.queryForObject("select email from account where id=?", String.class, id))
                .isEqualTo("consented@example.invalid");
    }

    /** UserInfo가 다른 회원을 가리키면 가입과 로그인 모두 거절한다. */
    @Test
    void refusesUserInfoForAnotherSubject() throws Exception {
        provider.grantedScope = "openid account_email";
        provider.userInfo = """
                {"sub":"other","email":"other@example.invalid","email_verified":true}
                """;
        var attempt = begin();
        mvc.perform(callback(attempt, claims(attempt, "member"), provider.key))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    /** 카카오 요청을 구글 경로에 제출해도 구글과 통신하지 않으며 원래 요청은 한 번만 유효하다. */
    @Test
    void bindsCallbackToKakaoAndConsumesItOnce() throws Exception {
        int before = provider.exchanges.get();
        var attempt = begin();
        mvc.perform(get("/api/v1/auth/social/google/callback").cookie(attempt.browser())
                        .param("state", attempt.state()).param("code", "local-code"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        assertThat(GOOGLE.exchanges.get()).isZero();
        var claims = claims(attempt, UUID.randomUUID().toString());
        ticket(attempt, claims);
        mvc.perform(callback(attempt, claims, provider.key))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        assertThat(provider.exchanges.get()).isEqualTo(before + 1);
    }

    /** 두 브라우저가 같은 카카오 계정으로 가입을 준비해도 한 회원만 생성된다. */
    @Test
    void refusesSecondRegistration() throws Exception {
        String subject = UUID.randomUUID().toString();
        var first = begin();
        var second = begin();
        var firstTicket = ticket(first, claims(first, subject));
        var secondTicket = ticket(second, claims(second, subject));
        complete(firstTicket);
        mvc.perform(post("/api/v1/accounts/social").with(csrf()).cookie(secondTicket)
                        .contentType(MediaType.APPLICATION_JSON).content(SIGNUP))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_SOCIAL_ALREADY_REGISTERED"));
        assertThat(db.queryForObject("select count(*) from auth_identity where provider='KAKAO' and provider_subject=?",
                Integer.class, subject)).isOne();
    }
}
