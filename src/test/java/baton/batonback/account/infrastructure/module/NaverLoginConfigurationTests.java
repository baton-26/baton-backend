package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.SocialClient;
import baton.batonback.account.domain.account.AuthProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;

/** 네이버 활성화와 다른 제공자 설정이 독립적이고 웹 공개 범위가 최소인지 확인한다. */
class NaverLoginConfigurationTests {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(GoogleLoginConfiguration.class, KakaoLoginConfiguration.class,
                    NaverLoginConfiguration.class)
            .withPropertyValues("BATON_GOOGLE_CLIENT_ID=test-google", "BATON_GOOGLE_CLIENT_SECRET=google-only",
                    "BATON_KAKAO_CLIENT_ID=test-kakao", "BATON_KAKAO_CLIENT_SECRET=kakao-only",
                    "BATON_NAVER_CLIENT_ID=test-naver", "BATON_NAVER_CLIENT_SECRET=naver-only");

    /** 세 제공자가 모두 활성화되어도 각각 지정한 설정을 사용한다. */
    @Test
    void activatesOnlySelectedProviders() {
        context.run(app -> assertThat(app).doesNotHaveBean(SocialClient.class));
        context.withPropertyValues("BATON_GOOGLE_ENABLED=true", "BATON_KAKAO_ENABLED=true",
                "BATON_NAVER_ENABLED=true").run(app -> {
            assertThat(app.getBeansOfType(SocialClient.class).values()).extracting(SocialClient::provider)
                    .containsExactlyInAnyOrder(AuthProvider.NAVER, AuthProvider.GOOGLE, AuthProvider.KAKAO);
            var proof = new SocialClient.Proof("v".repeat(43), "n".repeat(43));
            for (String name : new String[]{"google", "kakao", "naver"}) {
                var url = app.getBean(name + "SocialClient", SocialClient.class).authorize("state", proof);
                assertThat(url.toString()).contains("client_id=test-" + name).doesNotContain("client_secret");
            }
        });
    }

    /** 시크릿과 ID는 모두 필요하며 다른 제공자의 값으로 대체하지 않는다. */
    @Test
    void refusesIncompleteSettings() {
        for (String key : new String[]{"BATON_NAVER_CLIENT_ID", "BATON_NAVER_CLIENT_SECRET"}) {
            context.withPropertyValues("BATON_NAVER_ENABLED=true", key + "=").run(app -> {
                assertThat(app).hasFailed();
                assertThat(app.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasRootCauseMessage("네이버 로그인에 필요한 클라이언트 ID와 시크릿을 설정하세요.");
            });
        }
    }

    /** OIDC 전용 주소와 검증값만 쓰고 프로필 조회 권한은 요청하지 않는다. */
    @Test
    void requestsOnlyOpenId() {
        context.withPropertyValues("BATON_NAVER_ENABLED=true").run(app -> {
            var registration = app.getBean(ClientRegistration.class);
            var details = registration.getProviderDetails();
            assertThat(details.getIssuerUri()).isEqualTo("https://nid.naver.com");
            assertThat(details.getJwkSetUri()).isEqualTo("https://nid.naver.com/oauth2/jwks");
            assertThat(details.getTokenUri()).isEqualTo("https://nid.naver.com/oauth2/token");
            assertThat(details.getUserInfoEndpoint().getUri()).isNull();
            assertThat(registration.getRedirectUri()).isEqualTo("https://www.baton26.kr/api/v1/auth/social/naver/callback");
            assertThat(registration.getClientAuthenticationMethod()).isEqualTo(ClientAuthenticationMethod.CLIENT_SECRET_POST);
            var proof = new SocialClient.Proof("v".repeat(43), "n".repeat(43));
            var url = app.getBean(SocialClient.class).authorize("state", proof);
            assertThat(url.toString()).startsWith("https://nid.naver.com/oauth2/authorize?")
                    .doesNotContain("naver-only", "client_secret", proof.verifier(), proof.nonce());
            assertThat(UriComponentsBuilder.fromUri(url).build().getQueryParams().toSingleValueMap())
                    .containsEntry("client_id", "test-naver").containsEntry("response_type", "code")
                    .containsEntry("state", "state").containsEntry("scope", "openid")
                    .containsEntry("code_challenge_method", "S256").containsKeys("nonce", "code_challenge");
        });
    }
}
