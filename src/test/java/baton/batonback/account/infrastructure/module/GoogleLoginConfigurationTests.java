package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.SocialClient;
import baton.batonback.account.domain.account.AuthProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;

/** 테스트 전용 설정값으로 기능 스위치, 구글 접속 주소와 공개 가능한 인가 요청을 검사한다. */
class GoogleLoginConfigurationTests {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(GoogleLoginConfiguration.class)
            .withPropertyValues("BATON_GOOGLE_CLIENT_ID=local-test", "BATON_GOOGLE_CLIENT_SECRET=test-only");

    /** 인증 정보만 준비된 상태에서는 구글 인가 요청을 시작할 수 없다. */
    @Test
    void disabledByDefaultEvenWithCredentials() {
        context.run(app -> assertThat(app).hasNotFailed().doesNotHaveBean(SocialClient.class));
    }

    /** 설정 누락은 로그인 요청을 받기 전에 발견하며 값은 오류에 포함하지 않는다. */
    @Test
    void requiresBothCredentialsWhenEnabled() {
        for (String missing : new String[]{"BATON_GOOGLE_CLIENT_ID", "BATON_GOOGLE_CLIENT_SECRET"}) {
            context.withPropertyValues("BATON_GOOGLE_ENABLED=true", missing + "=").run(app -> {
                assertThat(app).hasFailed();
                assertThat(app.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasRootCauseMessage("구글 로그인에 필요한 클라이언트 ID와 비밀키를 설정하세요.");
            });
        }
    }

    /** 실제 구글과 통신하지 않고 바톤의 고정 주소, 최소 권한, 브라우저에 전달되는 값만 확인한다. */
    @Test
    void usesGoogleEndpointsAndRequestsOnlyIdentityAndEmail() {
        context.withPropertyValues("BATON_GOOGLE_ENABLED=true").run(app -> {
            assertThat(app).hasSingleBean(SocialClient.class);
            var details = app.getBean(ClientRegistration.class).getProviderDetails();
            assertThat(details.getTokenUri()).isEqualTo("https://oauth2.googleapis.com/token");
            assertThat(details.getIssuerUri()).isEqualTo("https://accounts.google.com");
            assertThat(details.getJwkSetUri()).isEqualTo("https://www.googleapis.com/oauth2/v3/certs");
            assertThat(details.getUserInfoEndpoint().getUri()).isNull();
            var client = app.getBean(SocialClient.class);
            var proof = new SocialClient.Proof("v".repeat(43), "n".repeat(43));
            var url = client.authorize("test-state", proof);
            assertThat(client.provider()).isEqualTo(AuthProvider.GOOGLE);
            assertThat(url.toString()).startsWith("https://accounts.google.com/o/oauth2/v2/auth?")
                    .doesNotContain("test-only", "client_secret", proof.verifier(), proof.nonce());
            var query = UriComponentsBuilder.fromUri(url).build().getQueryParams().toSingleValueMap();
            assertThat(query).containsEntry("client_id", "local-test")
                    .containsEntry("scope", "openid%20email")
                    .containsEntry("response_type", "code")
                    .containsEntry("state", "test-state")
                    .containsEntry("code_challenge_method", "S256")
                    .containsKeys("nonce", "code_challenge");
            assertThat(app.getBean(ClientRegistration.class).getRedirectUri())
                    .isEqualTo("https://www.baton26.kr/api/v1/auth/social/google/callback");
        });
    }
}
