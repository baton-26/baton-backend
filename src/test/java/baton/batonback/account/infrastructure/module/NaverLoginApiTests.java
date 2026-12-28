package baton.batonback.account.infrastructure.module;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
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

/** 실제 네이버 연동 코드와 로컬 OIDC 서버로 회원 식별과 일회성 인증을 검증한다. */
@SpringBootTest(properties = {"BATON_NAVER_ENABLED=true", "BATON_KAKAO_ENABLED=true", "baton.signup.enabled=true"})
class NaverLoginApiTests extends OidcWithdrawalSupport {

    private static final LocalOidcProvider NAVER = new LocalOidcProvider("naver");
    private static final LocalOidcProvider KAKAO = new LocalOidcProvider("kakao");

    @TestBean(name = "naverRegistration", methodName = "localNaver", enforceOverride = true)
    private ClientRegistration naver;
    @TestBean(name = "kakaoRegistration", methodName = "localKakao", enforceOverride = true)
    private ClientRegistration kakao;

    /** 공통 인증 실패·취소 검사에도 네이버 토큰을 사용한다. */
    NaverLoginApiTests() {
        super(NAVER);
    }

    /** 실제 네이버 키를 읽지 않고 토큰과 공개 키를 제공한다. */
    static ClientRegistration localNaver() throws Exception {
        return NAVER.start(new NaverLoginConfiguration().naverRegistration("local-naver", "naver-test-only"));
    }

    /** 교차 콜백이 외부로 나가지 않게 카카오도 로컬로 연결한다. */
    static ClientRegistration localKakao() throws Exception {
        return KAKAO.start(new KakaoLoginConfiguration().kakaoRegistration("local-kakao", "kakao-test-only"));
    }

    /** 테스트에서 사용한 서버를 종료한다. */
    @AfterAll
    static void closeProviders() {
        NAVER.close();
        KAKAO.close();
    }

    /** 카카오와 같은 번호가 있어도 이메일 없이 별도 회원으로 가입하고 다시 로그인한다. */
    @Test
    void usesOnlyNaverSubjectAndPostsCredentials() throws Exception {
        UUID other = member("OWNER");
        String subject = UUID.randomUUID().toString();
        db.update("update auth_identity set provider='KAKAO',provider_subject=?,password_hash=null where account_id=?",
                subject, other);
        var first = begin();
        UUID id = register(first, claims(first, subject).claim("azp", "local-naver"));
        checkProof(first);
        assertThat(provider.usedBasicAuth).isFalse();
        assertThat(UriComponentsBuilder.fromUriString("http://localhost/?" + provider.exchangeBody)
                .build().getQueryParams().toSingleValueMap())
                .containsEntry("client_id", "local-naver").containsEntry("client_secret", "naver-test-only")
                .containsEntry("grant_type", "authorization_code").containsEntry("code", "local-code");
        assertThat(id).isNotEqualTo(other);
        assertThat(contacts.canReceiveNotice(id)).isFalse();
        var again = begin();
        var result = mvc.perform(callback(again, claims(again, subject), provider.key))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-login"))
                .andReturn().getResponse();
        mvc.perform(get("/api/v1/auth/me").cookie(result.getCookie(ACCESS)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()));
        assertThat(provider.infoRequests.get()).isZero();
    }

    /** 명세에 없는 이메일 필드가 추가돼도 주소를 가져오거나 계정을 통합하지 않는다. */
    @Test
    void ignoresUnexpectedProfileClaims() throws Exception {
        var existing = member("OWNER");
        var first = begin();
        var id = register(first, claims(first, UUID.randomUUID().toString())
                .claim("email", address(existing)).claim("email_verified", true));
        assertThat(id).isNotEqualTo(existing);
        assertThat(db.queryForObject("select email from account where id=?", String.class, id)).isNull();
    }

    /** 다른 제공자의 콜백이나 이미 끝난 같은 콜백으로는 코드를 교환하지 않는다. */
    @Test
    void verifiesProviderAndConsumesOnce() throws Exception {
        var first = begin();
        int exchanges = provider.exchanges.get();
        mvc.perform(get("/api/v1/auth/social/kakao/callback").cookie(first.browser())
                        .param("state", first.state()).param("code", "local-code"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        assertThat(KAKAO.exchanges.get()).isZero();
        var claims = claims(first, UUID.randomUUID().toString());
        ticket(first, claims);
        mvc.perform(callback(first, claims, provider.key)).andExpect(status().isBadRequest());
        assertThat(provider.exchanges.get()).isEqualTo(exchanges + 1);
    }

    /** 두 브라우저에서 같은 신규 회원 번호로 가입해도 계정은 하나만 생성된다. */
    @Test
    void rejectsDuplicateSignup() throws Exception {
        String subject = UUID.randomUUID().toString();
        var first = begin();
        var second = begin();
        var one = ticket(first, claims(first, subject));
        var two = ticket(second, claims(second, subject));
        complete(one);
        mvc.perform(post("/api/v1/accounts/social").with(csrf()).cookie(two)
                        .contentType(MediaType.APPLICATION_JSON).content(SIGNUP))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_SOCIAL_ALREADY_REGISTERED"));
        assertThat(db.queryForObject("select count(*) from auth_identity where provider='NAVER' and provider_subject=?",
                Integer.class, subject)).isOne();
    }
}
