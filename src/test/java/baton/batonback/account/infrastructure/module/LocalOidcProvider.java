package baton.batonback.account.infrastructure.module;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.security.oauth2.client.registration.ClientRegistration;

/** 실제 인증 서버 대신 테스트 전용 공개 키, 코드 교환과 사용자 정보 응답을 제공한다. */
final class LocalOidcProvider {

    final String name;
    final AtomicInteger exchanges = new AtomicInteger();
    final AtomicInteger infoRequests = new AtomicInteger();
    private HttpServer server;
    RSAKey key;
    ClientRegistration registration;
    volatile String tokenResponse;
    volatile String exchangeBody;
    String grantedScope = "openid";
    volatile String userInfo;
    volatile boolean usedBasicAuth;

    /** 로컬 서버를 제공자별로 분리해 다른 테스트의 응답과 서명 키가 섞이지 않게 한다. */
    LocalOidcProvider(String name) {
        this.name = name;
    }

    /** 실제 설정의 서버 간 통신 주소만 테스트용 포트로 바꾼다. */
    ClientRegistration start(ClientRegistration original) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("local").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/keys", request -> reply(request, new JWKSet(key.toPublicJWK()).toString()));
        server.createContext("/token", request -> {
            exchanges.incrementAndGet();
            usedBasicAuth = request.getRequestHeaders().containsKey("Authorization");
            exchangeBody = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            reply(request, tokenResponse);
        });
        server.createContext("/userinfo", request -> {
            infoRequests.incrementAndGet();
            if (!"Bearer local".equals(request.getRequestHeaders().getFirst("Authorization")) || userInfo == null) {
                request.sendResponseHeaders(401, -1);
                request.close();
                return;
            }
            reply(request, userInfo);
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        var builder = ClientRegistration.withClientRegistration(original)
                .tokenUri(base + "/token").jwkSetUri(base + "/keys");
        if (original.getProviderDetails().getUserInfoEndpoint().getUri() != null) {
            builder.userInfoUri(base + "/userinfo");
        }
        registration = builder.build();
        return registration;
    }

    /** 테스트 서버에서 만든 JSON만 UTF-8로 전송한다. */
    private static void reply(HttpExchange request, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(200, bytes.length);
        try (var output = request.getResponseBody()) {
            output.write(bytes);
        }
    }

    /** 테스트에서 사용한 루프백 포트를 반환한다. */
    void close() {
        if (server != null) server.stop(0);
    }
}
