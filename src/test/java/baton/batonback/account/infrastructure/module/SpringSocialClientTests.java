package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.command.TokenSecrets;
import baton.batonback.account.application.port.SocialClient.Proof;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import baton.batonback.shared.BusinessException;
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
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 외부 계정 없이 루프백 제공자로 Spring Security의 코드 교환과 ID 토큰 검증을 확인한다. */
class SpringSocialClientTests {

    private static final Proof PROOF = new Proof("a".repeat(43), "b".repeat(43));
    private final AtomicReference<String> request = new AtomicReference<>();
    private final AtomicReference<String> token = new AtomicReference<>();
    private HttpServer server;
    private String issuer;

    /** 이 테스트가 발급한 응답만 돌려주며 실제 제공자에게 요청하지 않는다. */
    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/token", exchange -> {
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(exchange, token.get());
        });
        server.createContext("/me", exchange -> reply(exchange, "{\"id\":\"local-member\"}"));
        server.start();
    }

    /** 테스트가 끝나면 임시 포트를 닫는다. */
    @AfterEach
    void stop() {
        server.stop(0);
    }

    /** 테스트용 JSON을 인코딩한 실제 바이트 수만큼 응답한다. */
    private void reply(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var stream = exchange.getResponseBody()) {
            stream.write(bytes);
        }
    }

    /** 서버에 등록한 고정 복귀 주소와 PKCE 설정을 사용한다. */
    private ClientRegistration.Builder registration() {
        return ClientRegistration.withRegistrationId("google").clientId("test-client").clientSecret("test-only")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationUri("https://provider.example.invalid/authorize").tokenUri(issuer + "/token")
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .redirectUri("https://example.invalid/api/v1/auth/social/google/callback");
    }

    /** 인가 주소에는 검증값의 해시만, 서버 간 코드 교환에는 원문을 담는다. */
    @Test
    void codeExchangeUsesPkceAndUserInfo() {
        var registration = registration().scope("profile").userInfoUri(issuer + "/me").userNameAttributeName("id").build();
        var client = new SpringSocialClient(AuthProvider.GOOGLE, registration, new SocialDisconnect(),
                user -> new SocialIdentity(AuthProvider.GOOGLE, user.getName(), null, false));
        var query = UriComponentsBuilder.fromUri(client.authorize("state", PROOF)).build().getQueryParams();
        assertThat(query.getFirst("code_challenge")).isEqualTo(TokenSecrets.digest(PROOF.verifier()));
        assertThat(query.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(query.getFirst("nonce")).isNull();
        token.set("{\"access_token\":\"local-token\",\"token_type\":\"Bearer\",\"expires_in\":120}");
        assertThat(client.authenticate("state", PROOF, "local-code").subject()).isEqualTo("local-member");
        assertThat(request.get()).contains("code_verifier=" + PROOF.verifier(), "code=local-code");
    }

    /** OIDC ID 토큰의 서명이 맞더라도 다른 인증 요청의 nonce는 거절해야 한다. */
    @Test
    void oidcComparesSignedNonceWithOriginalRequest() throws Exception {
        var key = new RSAKeyGenerator(2048).keyID("local").generate();
        server.createContext("/keys", exchange -> reply(exchange, new JWKSet(key.toPublicJWK()).toString()));
        var registration = registration().scope("openid").issuerUri(issuer).jwkSetUri(issuer + "/keys").build();
        var client = new SpringSocialClient(AuthProvider.GOOGLE, registration, new SocialDisconnect(),
                user -> new SocialIdentity(AuthProvider.GOOGLE, user.getName(), null, false));
        String nonce = UriComponentsBuilder.fromUri(client.authorize("state", PROOF)).build()
                .getQueryParams().getFirst("nonce");
        assertThat(nonce).isEqualTo(TokenSecrets.digest(PROOF.nonce()));
        token.set(idTokenResponse(key, nonce));
        assertThat(client.authenticate("state", PROOF, "first").subject()).isEqualTo("oidc-member");
        token.set(idTokenResponse(key, "different-request"));
        assertThatThrownBy(() -> client.authenticate("state", PROOF, "next"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode().code()).isEqualTo("AUTH_SOCIAL_INVALID"));
    }

    /** 테스트 서버 안에서만 사용하는 키로 짧은 수명의 ID 토큰을 발급한다. */
    private String idTokenResponse(RSAKey key, String nonce) throws Exception {
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder().subject("oidc-member").audience("test-client")
                .issuer(issuer).issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(120)))
                .claim("nonce", nonce).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return """
                {"access_token":"local","token_type":"Bearer","expires_in":120,"id_token":"%s"}
                """.formatted(jwt.serialize());
    }
}
