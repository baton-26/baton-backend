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

/** 외부 통신 없이 구글과 카카오의 설정 분리 및 카카오 인가 요청을 검증한다. */
class KakaoLoginConfigurationTests {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(KakaoLoginConfiguration.class, GoogleLoginConfiguration.class)
            .withPropertyValues("BATON_KAKAO_CLIENT_ID=local-kakao", "BATON_KAKAO_CLIENT_SECRET=kakao-test-only",
                    "BATON_GOOGLE_CLIENT_ID=local-google", "BATON_GOOGLE_CLIENT_SECRET=google-test-only");

    /** 실제로 활성화한 로그인 수단만 등록하며 두 설정을 서로의 대체 값으로 사용하지 않는다. */
    @Test
    void providerSwitchesAreIndependent() {
        context.run(app -> assertThat(app).hasNotFailed().doesNotHaveBean(SocialClient.class));
        context.withPropertyValues("BATON_GOOGLE_ENABLED=true").run(app ->
                assertThat(app.getBean(SocialClient.class).provider()).isEqualTo(AuthProvider.GOOGLE));
        context.withPropertyValues("BATON_GOOGLE_ENABLED=true", "BATON_KAKAO_ENABLED=true").run(app -> {
            assertThat(app.getBeansOfType(SocialClient.class)).hasSize(2);
            var proof = new SocialClient.Proof("v".repeat(43), "n".repeat(43));
            assertThat(app.getBean("kakaoSocialClient", SocialClient.class).authorize("state", proof).toString())
                    .contains("client_id=local-kakao").doesNotContain("local-google");
            assertThat(app.getBean("googleSocialClient", SocialClient.class).authorize("state", proof).toString())
                    .contains("client_id=local-google").doesNotContain("local-kakao");
        });
    }

    /** 기능이 켜졌는데 두 항목 중 하나가 누락되면 입력값을 출력하지 않고 시작을 중단한다. */
    @Test
    void requiresBothKakaoCredentials() {
        for (String missing : new String[]{"BATON_KAKAO_CLIENT_ID", "BATON_KAKAO_CLIENT_SECRET"}) {
            context.withPropertyValues("BATON_KAKAO_ENABLED=true", missing + "=").run(app -> {
                assertThat(app).hasFailed();
                assertThat(app.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasRootCauseMessage("카카오 로그인에 필요한 REST API 키와 클라이언트 시크릿을 설정하세요.");
            });
        }
    }

    /** 웹 콜백과 카카오 접속 주소를 고정하고 인가 화면에는 추가 동의와 비밀값을 보내지 않는다. */
    @Test
    void requestsOpenIdWithPkceAndNonce() {
        context.withPropertyValues("BATON_KAKAO_ENABLED=true").run(app -> {
            var registration = app.getBean(ClientRegistration.class);
            assertThat(registration.getRedirectUri()).isEqualTo("https://www.baton26.kr/api/v1/auth/social/kakao/callback");
            assertThat(registration.getClientAuthenticationMethod()).isEqualTo(ClientAuthenticationMethod.CLIENT_SECRET_POST);
            var details = registration.getProviderDetails();
            assertThat(details.getTokenUri()).isEqualTo("https://kauth.kakao.com/oauth/token");
            assertThat(details.getIssuerUri()).isEqualTo("https://kauth.kakao.com");
            assertThat(details.getJwkSetUri()).isEqualTo("https://kauth.kakao.com/.well-known/jwks.json");
            assertThat(details.getUserInfoEndpoint().getUri()).isEqualTo("https://kapi.kakao.com/v1/oidc/userinfo");
            var client = app.getBean(SocialClient.class);
            var proof = new SocialClient.Proof("v".repeat(43), "n".repeat(43));
            var url = client.authorize("local-state", proof);
            assertThat(client.provider()).isEqualTo(AuthProvider.KAKAO);
            assertThat(url.toString()).startsWith("https://kauth.kakao.com/oauth/authorize?")
                    .doesNotContain("kakao-test-only", "client_secret", proof.verifier(), proof.nonce());
            assertThat(UriComponentsBuilder.fromUri(url).build().getQueryParams().toSingleValueMap())
                    .containsEntry("scope", "openid").containsEntry("response_type", "code")
                    .containsEntry("state", "local-state").containsEntry("code_challenge_method", "S256")
                    .containsKeys("nonce", "code_challenge");
        });
    }
}
