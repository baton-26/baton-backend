package baton.batonback.account.infrastructure.module;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.api.AccountContact;
import baton.batonback.account.application.command.TokenSecrets;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** OIDC 제공자 공통으로 실제 보안 필터, 서명 검증, Redis와 PostgreSQL을 거쳐 로그인한다. */
abstract class OidcLoginApiSupport extends AuthenticatedApiSupport {

    final LocalOidcProvider provider;
    final String root;
    static final String SOCIAL = "__Host-baton-social";
    static final String ACCESS = "__Host-baton-access";
    static final String SIGNUP = """
            {"role":"INSTRUCTOR","agreedTerms":[{"type":"SERVICE_TERMS","version":"0.1"},
                {"type":"PRIVACY_POLICY","version":"0.1"}]}
            """;

    @Autowired AccountContact contacts;

    /** 같은 브라우저 절차를 제공자별로 독립된 모의 서버에 연결한다. */
    OidcLoginApiSupport(LocalOidcProvider provider) {
        this.provider = provider;
        this.root = "/api/v1/auth/social/" + provider.name;
    }

    /** 한 브라우저의 요청에서 제공자가 받은 검증값만 보관한다. */
    record Attempt(Cookie browser, String state, String nonce, String challenge) {

        /** 테스트 진단 메시지에도 일회용 정보를 표시하지 않는다. */
        @Override
        public String toString() {
            return "Attempt[가림]";
        }
    }

    /** CSRF 보호를 통과한 웹 요청에서 브라우저 전용 쿠키와 인가 주소를 받는다. */
    Attempt begin() throws Exception {
        var response = mvc.perform(post(root + "/start").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        String url = JsonPath.read(response.getContentAsString(), "$.authorizationUrl");
        var query = UriComponentsBuilder.fromUriString(url).build().getQueryParams();
        assertThat(URLDecoder.decode(query.getFirst("redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo(provider.registration.getRedirectUri());
        return new Attempt(response.getCookie(SOCIAL), query.getFirst("state"),
                query.getFirst("nonce"), query.getFirst("code_challenge"));
    }

    /** 테스트용 ID 토큰의 기본 클레임을 만들고 요청별 nonce를 반영한다. */
    JWTClaimsSet.Builder claims(Attempt attempt, String subject) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(provider.registration.getProviderDetails().getIssuerUri())
                .subject(subject).audience(provider.registration.getClientId())
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(180)))
                .claim("nonce", attempt.nonce());
    }

    /** 모의 서버의 서명 키로 응답을 준비하고 브라우저는 인가 코드와 state만 돌려준다. */
    MockHttpServletRequestBuilder callback(Attempt attempt, JWTClaimsSet.Builder claims, RSAKey signer)
            throws Exception {
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("local").build(), claims.build());
        token.sign(new RSASSASigner(signer));
        provider.tokenResponse = """
                {"access_token":"local","token_type":"Bearer","expires_in":180,"id_token":"%s","scope":"%s"}
                """.formatted(token.serialize(), provider.grantedScope);
        return get(root + "/callback").cookie(attempt.browser()).param("state", attempt.state())
                .param("code", "local-code");
    }

    /** 가입 대기와 자동 로그인을 거쳐 신규 회원 한 명을 만든다. */
    UUID register(Attempt attempt, JWTClaimsSet.Builder claims) throws Exception {
        return complete(ticket(attempt, claims));
    }

    /** 로그인 권한이 없는 일회용 가입 쿠키를 받는다. */
    Cookie ticket(Attempt attempt, JWTClaimsSet.Builder claims) throws Exception {
        var pending = mvc.perform(callback(attempt, claims, provider.key)).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-signup")).andReturn().getResponse();
        assertThat(pending.getCookie(ACCESS)).isNull();
        return pending.getCookie(SOCIAL);
    }

    /** 역할과 필수 약관을 제출하고 로그인 쿠키와 가입한 회원 번호를 확인한다. */
    UUID complete(Cookie ticket) throws Exception {
        var result = mvc.perform(post("/api/v1/accounts/social").with(csrf()).cookie(ticket)
                        .contentType(MediaType.APPLICATION_JSON).content(SIGNUP))
                .andExpect(status().isCreated()).andReturn().getResponse();
        assertThat(result.getCookie(ACCESS).isHttpOnly()).isTrue();
        return UUID.fromString(JsonPath.read(result.getContentAsString(), "$.id"));
    }

    /** 코드 교환 시 브라우저에 보낸 검증값에 대응하는 원문과 고정 복귀 주소를 전달한다. */
    void checkProof(Attempt attempt) {
        var form = UriComponentsBuilder.fromUriString("http://localhost/?" + provider.exchangeBody)
                .build().getQueryParams();
        assertThat(TokenSecrets.digest(form.getFirst("code_verifier"))).isEqualTo(attempt.challenge());
        assertThat(URLDecoder.decode(form.getFirst("redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo(provider.registration.getRedirectUri());
    }

    /** 검증에 실패하면 어떠한 로그인·가입 쿠키도 발급하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"issuer", "audience", "expired", "subject", "nonce", "no-nonce", "signature"})
    void rejectsInvalidIdToken(String variant) throws Exception {
        var attempt = begin();
        var claims = claims(attempt, UUID.randomUUID().toString());
        RSAKey signer = provider.key;
        switch (variant) {
            case "issuer" -> claims.issuer("https://example.invalid");
            case "audience" -> claims.audience("other-client");
            case "expired" -> claims.issueTime(Date.from(Instant.now().minusSeconds(600)))
                    .expirationTime(Date.from(Instant.now().minusSeconds(300)));
            case "subject" -> claims.subject(null);
            case "nonce" -> claims.claim("nonce", "another-request");
            case "no-nonce" -> claims.claim("nonce", null);
            case "signature" -> signer = new RSAKeyGenerator(2048).generate();
            default -> throw new AssertionError(variant);
        }
        mvc.perform(callback(attempt, claims, signer)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    /** 취소와 취소한 요청의 재사용 모두 제공자와 코드를 교환하기 전에 거절한다. */
    @Test
    void cancellationConsumesTheAttemptBeforeExchange() throws Exception {
        var attempt = begin();
        int before = provider.exchanges.get();
        mvc.perform(get(root + "/callback").cookie(attempt.browser())
                        .param("state", attempt.state()).param("error", "access_denied"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_CANCELLED"));
        mvc.perform(callback(attempt, claims(attempt, "cancelled"), provider.key))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        assertThat(provider.exchanges.get()).isEqualTo(before);
    }

    /** 브라우저에서 검증을 마친 취소만 안내하고 같은 요청을 다시 쓰면 실패로 돌려보낸다. */
    @Test
    void browserCancellationConsumesStateAndReturnsOnlyTheOutcome() throws Exception {
        var attempt = begin();
        int before = provider.exchanges.get();
        var cancel = get(root + "/callback").cookie(attempt.browser())
                .header("Sec-Fetch-Mode", "navigate")
                .param("state", attempt.state()).param("error", "access_denied")
                .param("error_description", "private details").param("returnTo", "https://outside.invalid/");
        mvc.perform(cancel).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-error&reason=cancelled"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().doesNotExist("Set-Cookie")).andExpect(content().string(""));
        mvc.perform(cancel).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-error&reason=failed"))
                .andExpect(header().doesNotExist("Set-Cookie")).andExpect(content().string(""));
        assertThat(provider.exchanges.get()).isEqualTo(before);
    }

    /** 제공자 응답을 검증할 수 없어도 인가 코드와 세부 사유를 브라우저에 돌려주지 않는다. */
    @Test
    void invalidBrowserProofReturnsToAuthWithoutCredentials() throws Exception {
        var attempt = begin();
        var invalid = claims(attempt, UUID.randomUUID().toString()).claim("nonce", "different");
        var result = mvc.perform(callback(attempt, invalid, provider.key)
                        .header("Sec-Fetch-Mode", "navigate").accept(MediaType.TEXT_HTML))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-error&reason=failed"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().doesNotExist("Set-Cookie")).andExpect(content().string(""))
                .andReturn().getResponse();
        assertThat(result.getHeader("Cache-Control")).contains("no-store");
    }
}
