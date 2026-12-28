package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.SocialClient;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.EmailAddress;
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

/** 구글 로그인을 명시적으로 켠 서버에서만 웹용 OpenID Connect 클라이언트를 등록한다. */
@Configuration(proxyBeanMethods = false)
@Import(SocialDisconnect.class)
@ConditionalOnProperty(name = "baton.google.enabled", havingValue = "true")
class GoogleLoginConfiguration {

    /** 구글에 등록한 복귀 주소를 사용한다. 브라우저가 보낸 호스트나 복귀 주소를 사용하지 않는다. */
    @Bean
    ClientRegistration googleRegistration(@Value("${baton.google.client-id:}") String clientId,
            @Value("${baton.google.client-secret:}") String clientSecret) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw new IllegalStateException("구글 로그인에 필요한 클라이언트 ID와 비밀키를 설정하세요.");
        }
        // 필요한 정보는 서명을 검증한 ID 토큰에 있다. 별도 프로필 조회나 오프라인 권한은 요청하지 않는다.
        return ClientRegistration.withRegistrationId("google")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://www.baton26.kr/api/v1/auth/social/google/callback")
                .scope("openid", "email")
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .tokenUri("https://oauth2.googleapis.com/token")
                .issuerUri("https://accounts.google.com")
                .jwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .build();
    }

    /** 인가 코드 교환, PKCE와 ID 토큰 검증은 공통 클라이언트에 맡긴다. */
    @Bean
    SocialClient googleSocialClient(@Qualifier("googleRegistration") ClientRegistration registration,
            SocialDisconnect disconnect) {
        return new SpringSocialClient(AuthProvider.GOOGLE, registration, disconnect,
                GoogleLoginConfiguration::identity);
    }

    /** 구글 회원 번호로 계정을 찾는다. 이메일이 없으면 알림을 받을 수 없는 상태로 가입한다. */
    private static SocialIdentity identity(OAuth2User user) {
        if (!(user instanceof OidcUser google)) {
            throw new IllegalArgumentException("구글 ID 토큰이 필요합니다.");
        }
        var token = google.getIdToken();
        String email = token.getEmail();
        EmailAddress address = email == null || email.isBlank() ? null : new EmailAddress(email);
        boolean verified = address != null && Boolean.TRUE.equals(token.getEmailVerified());
        return new SocialIdentity(AuthProvider.GOOGLE, token.getSubject(), address, verified);
    }
}
