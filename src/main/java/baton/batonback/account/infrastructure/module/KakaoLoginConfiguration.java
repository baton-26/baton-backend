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
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.util.StringUtils;

/** 운영자가 카카오 로그인을 켰을 때만 웹용 OpenID Connect 클라이언트를 등록한다. */
@Configuration(proxyBeanMethods = false)
@Import(SocialDisconnect.class)
@ConditionalOnProperty(name = "baton.kakao.enabled", havingValue = "true")
class KakaoLoginConfiguration {

    /** REST API 키와 시크릿은 서버에서 주입하며, 코드 교환 시 카카오가 요구하는 POST 본문으로 보낸다. */
    @Bean
    ClientRegistration kakaoRegistration(@Value("${baton.kakao.client-id:}") String clientId,
            @Value("${baton.kakao.client-secret:}") String clientSecret) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw new IllegalStateException("카카오 로그인에 필요한 REST API 키와 클라이언트 시크릿을 설정하세요.");
        }
        return ClientRegistration.withRegistrationId("kakao")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://www.baton26.kr/api/v1/auth/social/kakao/callback")
                // 이메일은 카카오 앱의 선택 동의 항목이다. 로그인을 위해 추가 동의를 강제하지 않는다.
                .scope("openid")
                .authorizationUri("https://kauth.kakao.com/oauth/authorize")
                .tokenUri("https://kauth.kakao.com/oauth/token")
                .issuerUri("https://kauth.kakao.com")
                .jwkSetUri("https://kauth.kakao.com/.well-known/jwks.json")
                .userInfoUri("https://kapi.kakao.com/v1/oidc/userinfo")
                .userNameAttributeName("sub")
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .build();
    }

    /** 이메일 제공에 동의한 경우에만 인증 여부를 조회한다. Spring이 두 응답의 회원 번호를 대조한다. */
    @Bean
    SocialClient kakaoSocialClient(@Qualifier("kakaoRegistration") ClientRegistration registration,
            SocialDisconnect disconnect) {
        var users = new OidcUserService();
        users.setRetrieveUserInfo(request -> request.getAccessToken().getScopes().contains("account_email")
                || StringUtils.hasText(request.getIdToken().getEmail()));
        return new SpringSocialClient(AuthProvider.KAKAO, registration, disconnect,
                KakaoLoginConfiguration::identity, users);
    }

    /** 회원은 ID 토큰의 sub로 찾는다. 주소와 인증 여부는 같은 UserInfo 응답에서만 채택한다. */
    private static SocialIdentity identity(OAuth2User user) {
        if (!(user instanceof OidcUser kakao)) {
            throw new IllegalArgumentException("카카오 ID 토큰이 필요합니다.");
        }
        var info = kakao.getUserInfo();
        EmailAddress address = null;
        if (info != null && Boolean.TRUE.equals(info.getEmailVerified()) && StringUtils.hasText(info.getEmail())) {
            address = new EmailAddress(info.getEmail());
        }
        return new SocialIdentity(AuthProvider.KAKAO, kakao.getIdToken().getSubject(), address, address != null);
    }
}
