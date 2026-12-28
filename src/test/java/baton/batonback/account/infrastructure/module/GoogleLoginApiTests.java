package baton.batonback.account.infrastructure.module;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.api.AccountContact;
import baton.batonback.account.application.command.TokenSecrets;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 로컬 구글 응답과 실제 Spring Security, Redis, PostgreSQL을 거쳐 브라우저 로그인을 검증한다. */
@SpringBootTest(properties = {"BATON_GOOGLE_ENABLED=true", "baton.signup.enabled=true"})
class GoogleLoginApiTests extends AuthenticatedApiSupport {

    private static final String GOOGLE = "/api/v1/auth/social/google";
    private static final String SOCIAL = "__Host-baton-social";
    private static final String ACCESS = "__Host-baton-access";
    private static final String SIGNUP = """
            {"role":"INSTRUCTOR","agreedTerms":[{"type":"SERVICE_TERMS","version":"0.1"},
                {"type":"PRIVACY_POLICY","version":"0.1"}]}
            """;
    private static final AtomicInteger EXCHANGES = new AtomicInteger();
    private static HttpServer server;
    private static RSAKey key;
    private static volatile String tokenResponse;
    private static volatile String exchangeBody;

    @Autowired private AccountContact contacts;
    @TestBean(name = "googleRegistration", methodName = "localRegistration", enforceOverride = true)
    private ClientRegistration registration;

    /** 구글로 나가는 두 요청만 루프백으로 돌린다. 제공자 식별자와 검증 규칙은 그대로 사용한다. */
    static ClientRegistration localRegistration() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("local").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/keys", request -> reply(request, new JWKSet(key.toPublicJWK()).toString()));
        server.createContext("/token", request -> {
            EXCHANGES.incrementAndGet();
            exchangeBody = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            reply(request, tokenResponse);
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        var google = new GoogleLoginConfiguration().googleRegistration("test-client", "test-only");
        return ClientRegistration.withClientRegistration(google)
                .tokenUri(base + "/token").jwkSetUri(base + "/keys").build();
    }

    /** 테스트가 끝난 뒤에만 공개 키와 코드 교환 서버를 닫는다. */
    @AfterAll
    static void closeProvider() {
        if (server != null) server.stop(0);
    }

    /** 외부 네트워크와 분리한 서버에서 JSON 응답을 보낸다. */
    private static void reply(HttpExchange request, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(200, bytes.length);
        try (var output = request.getResponseBody()) {
            output.write(bytes);
        }
    }

    /** 한 브라우저의 요청에서 구글이 받은 검증값만 보관한다. */
    private record Attempt(Cookie browser, String state, String nonce, String challenge) {

        /** 테스트 진단 메시지에도 일회용 정보를 표시하지 않는다. */
        @Override
        public String toString() {
            return "Attempt[가림]";
        }
    }

    /** CSRF 보호를 통과한 웹 요청에서 브라우저 전용 쿠키와 인가 주소를 받는다. */
    private Attempt begin() throws Exception {
        var response = mvc.perform(post(GOOGLE + "/start").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        String url = JsonPath.read(response.getContentAsString(), "$.authorizationUrl");
        var query = UriComponentsBuilder.fromUriString(url).build().getQueryParams();
        assertThat(URLDecoder.decode(query.getFirst("redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo(registration.getRedirectUri());
        return new Attempt(response.getCookie(SOCIAL), query.getFirst("state"),
                query.getFirst("nonce"), query.getFirst("code_challenge"));
    }

    /** 테스트용 ID 토큰의 기본 클레임을 만들고 요청별 nonce를 반영한다. */
    private JWTClaimsSet.Builder claims(Attempt attempt, String subject) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer("https://accounts.google.com").subject(subject)
                .audience("test-client").issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(180)))
                .claim("nonce", attempt.nonce());
    }

    /** 모의 서버의 서명 키로 응답을 준비하고 브라우저는 인가 코드와 state만 돌려준다. */
    private MockHttpServletRequestBuilder callback(Attempt attempt, JWTClaimsSet.Builder claims, RSAKey signer)
            throws Exception {
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("local").build(), claims.build());
        token.sign(new RSASSASigner(signer));
        tokenResponse = """
                {"access_token":"local","token_type":"Bearer","expires_in":180,"id_token":"%s"}
                """.formatted(token.serialize());
        return get(GOOGLE + "/callback").cookie(attempt.browser()).param("state", attempt.state())
                .param("code", "local-code");
    }

    /** 가입 대기와 자동 로그인을 거쳐 신규 회원 한 명을 만든다. */
    private UUID register(Attempt attempt, JWTClaimsSet.Builder claims) throws Exception {
        var pending = mvc.perform(callback(attempt, claims, key)).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-signup")).andReturn().getResponse();
        assertThat(pending.getCookie(ACCESS)).isNull();
        var result = mvc.perform(post("/api/v1/accounts/social").with(csrf()).cookie(pending.getCookie(SOCIAL))
                        .contentType(MediaType.APPLICATION_JSON).content(SIGNUP))
                .andExpect(status().isCreated()).andReturn().getResponse();
        assertThat(result.getCookie(ACCESS).isHttpOnly()).isTrue();
        return UUID.fromString(JsonPath.read(result.getContentAsString(), "$.id"));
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
        var form = UriComponentsBuilder.fromUriString("http://localhost/?" + exchangeBody).build().getQueryParams();
        assertThat(TokenSecrets.digest(form.getFirst("code_verifier"))).isEqualTo(first.challenge());
        assertThat(URLDecoder.decode(form.getFirst("redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo(registration.getRedirectUri());

        var second = begin();
        var result = mvc.perform(callback(second, claims(second, subject), key)).andExpect(status().isSeeOther())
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

    /** 검증에 실패하면 어떠한 로그인·가입 쿠키도 발급하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"issuer", "audience", "expired", "subject", "nonce", "signature"})
    void rejectsInvalidIdToken(String variant) throws Exception {
        var attempt = begin();
        var claims = claims(attempt, UUID.randomUUID().toString());
        RSAKey signer = key;
        switch (variant) {
            case "issuer" -> claims.issuer("https://example.invalid");
            case "audience" -> claims.audience("other-client");
            case "expired" -> claims.issueTime(Date.from(Instant.now().minusSeconds(600)))
                    .expirationTime(Date.from(Instant.now().minusSeconds(300)));
            case "subject" -> claims.subject(null);
            case "nonce" -> claims.claim("nonce", "another-request");
            case "signature" -> signer = new RSAKeyGenerator(2048).generate();
            default -> throw new AssertionError(variant);
        }
        mvc.perform(callback(attempt, claims, signer)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    /** 취소와 취소한 요청의 재사용 모두 구글과 코드를 교환하기 전에 거절한다. */
    @Test
    void cancellationConsumesTheAttemptBeforeExchange() throws Exception {
        var attempt = begin();
        int before = EXCHANGES.get();
        mvc.perform(get(GOOGLE + "/callback").cookie(attempt.browser())
                        .param("state", attempt.state()).param("error", "access_denied"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_CANCELLED"));
        mvc.perform(callback(attempt, claims(attempt, "cancelled"), key))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        assertThat(EXCHANGES.get()).isEqualTo(before);
    }
}
