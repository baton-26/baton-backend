package baton.batonback.account;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.application.port.SocialClient;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.SocialIdentity;
import baton.batonback.shared.BusinessException;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 외부 제공자만 대체하고 바톤의 보안 필터, Redis와 PostgreSQL을 그대로 거친다. */
@Import(SocialApiSupport.Providers.class)
abstract class SocialApiSupport extends AuthenticatedApiSupport {

    protected static final String ROOT = "/api/v1/auth/social/";
    protected static final String SOCIAL = "__Host-baton-social";
    protected static final String ACCESS = "__Host-baton-access";
    protected static final String REFRESH = "__Host-baton-refresh";
    @Autowired private TestClient client;

    /** 테스트 컨테이너를 사용하는 테스트에서만 제공자를 등록한다. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Providers {
        /** 등록된 제공자 하나만 노출해 다른 제공자가 비활성인 경우도 검사한다. */
        @Bean
        TestClient testClient() {
            return new TestClient();
        }
    }

    /** 임의의 테스트용 코드가 실제로 발급된 경우에만 신원을 돌려준다. */
    static class TestClient implements SocialClient {
        private final ConcurrentHashMap<String, SocialIdentity> identities = new ConcurrentHashMap<>();

        /** {@inheritDoc} */
        @Override
        public AuthProvider provider() {
            return AuthProvider.GOOGLE;
        }

        /** 이 대역은 일반 로그인에만 쓴다. 탈퇴는 로컬 OIDC 서버로 검증한다. */
        @Override
        public URI authorizeWithdrawal(String state, Proof proof) {
            throw new AssertionError("일반 로그인에서 탈퇴를 시작할 수 없습니다.");
        }

        /** 로그인 코드를 탈퇴 재인증으로 사용하면 실패해야 한다. */
        @Override
        public Reauthentication reauthenticate(String state, Proof proof, String code) {
            throw new AssertionError("탈퇴 코드 교환을 요청하지 않았습니다.");
        }

        /** {@inheritDoc} */
        @Override
        public URI authorize(String state, Proof proof) {
            return URI.create("https://provider.example.invalid/authorize?state=" + state);
        }

        /** {@inheritDoc} */
        @Override
        public SocialIdentity authenticate(String state, Proof proof, String code) {
            var identity = identities.remove(code);
            if (identity == null) throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
            return identity;
        }
    }

    /** 한 브라우저가 시작한 로그인과 모의 제공자의 응답이다. */
    record Attempt(Cookie browser, String state, String code) {
        /** 테스트 실패 메시지에 쿠키를 표시하지 않는다. */
        @Override
        public String toString() {
            return "Attempt[가림]";
        }
    }

    /** 실제 웹의 CSRF 발급 API에서 쿠키와 헤더를 얻는다. */
    protected MockHttpServletRequestBuilder webPost(String url, String body) throws Exception {
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn().getResponse();
        return post(url).cookie(csrf.getCookie("__Host-baton-csrf"))
                .header((String) JsonPath.read(csrf.getContentAsString(), "$.header"),
                        (String) JsonPath.read(csrf.getContentAsString(), "$.token"))
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** 테스트 제공자의 회원을 정하고 로그인 화면을 거쳐 서버가 생성한 state를 읽는다. */
    protected Attempt begin(SocialIdentity identity, boolean remember) throws Exception {
        String code = UUID.randomUUID().toString();
        client.identities.put(code, identity);
        var response = mvc.perform(webPost(ROOT + "google/start", "{\"rememberMe\":" + remember + "}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        String url = JsonPath.read(response.getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        return new Attempt(response.getCookie(SOCIAL), state, code);
    }

    /** 지정한 제공자 회원 번호와 선택적인 메일 주소를 돌려주는 테스트다. */
    protected SocialIdentity identity(String subject, String email, boolean verified) {
        return new SocialIdentity(AuthProvider.GOOGLE, subject, email == null ? null : new EmailAddress(email), verified);
    }

    /** 실제 브라우저처럼 시작 쿠키와 제공자가 돌려준 state 및 코드를 함께 보낸다. */
    protected MockHttpServletRequestBuilder callback(Attempt attempt) {
        return get(ROOT + "google/callback").cookie(attempt.browser())
                .param("state", attempt.state()).param("code", attempt.code());
    }
}
