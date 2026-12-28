package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.SocialClient;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;

/** 웹 네이버 로그인을 켰을 때만 OpenID Connect 클라이언트를 등록한다. */
@Configuration(proxyBeanMethods = false)
@Import(SocialDisconnect.class)
@ConditionalOnProperty(name = "baton.naver.enabled", havingValue = "true")
class NaverLoginConfiguration {

    /** 네이버 OIDC 전용 주소와 고정 콜백을 사용하고 인증 정보는 코드 교환의 POST 본문으로만 전달한다. */
    @Bean
    ClientRegistration naverRegistration(@Value("${baton.naver.client-id:}") String clientId,
            @Value("${baton.naver.client-secret:}") String clientSecret) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw new IllegalStateException("네이버 로그인에 필요한 클라이언트 ID와 시크릿을 설정하세요.");
        }
        return ClientRegistration.withRegistrationId("naver")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://www.baton26.kr/api/v1/auth/social/naver/callback")
                .scope("openid")
                .authorizationUri("https://nid.naver.com/oauth2/authorize")
                .tokenUri("https://nid.naver.com/oauth2/token")
                .issuerUri("https://nid.naver.com")
                .jwkSetUri("https://nid.naver.com/oauth2/jwks")
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .build();
    }

    /** 코드 교환과 ID 토큰 검증은 기존 로그인 절차를 사용한다. */
    @Bean
    SocialClient naverSocialClient(@Qualifier("naverRegistration") ClientRegistration registration,
            SocialDisconnect disconnect) {
        return new SpringSocialClient(AuthProvider.NAVER, registration, disconnect,
                NaverLoginConfiguration::identity);
    }

    /** 앱별 고유 식별자만 채택한다. 프로필을 요청하지 않고 알림 이메일은 바톤에서 별도 인증한다. */
    private static SocialIdentity identity(OAuth2User user) {
        if (!(user instanceof OidcUser naver)) {
            throw new IllegalArgumentException("네이버 ID 토큰이 필요합니다.");
        }
        return new SocialIdentity(AuthProvider.NAVER, naver.getIdToken().getSubject(), null, false);
    }
}
