package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.command.TokenSecrets;
import baton.batonback.account.application.port.SocialClient;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.InvalidValueException;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import baton.batonback.shared.BusinessException;
import java.net.URI;
import java.util.Locale;
import java.util.function.Function;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationProvider;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.client.RestClientException;

/**
 * 명시적으로 등록한 제공자만 사용하는 Spring Security 인가 코드 처리기다.
 * 검증된 사용자 속성의 해석은 제공자별로 주입하고 외부 토큰은 저장하지 않는다.
 */
final class SpringSocialClient implements SocialClient {

    private final AuthProvider provider;
    private final ClientRegistration registration;
    private final Function<OAuth2User, SocialIdentity> identify;
    private final SocialDisconnect disconnect;
    private final boolean oidc;
    private final AuthenticationProvider authentication;

    /** 고정 복귀 주소와 제공자별 인증 규격을 설정한다. 설정이 없으면 이 빈도 등록하지 않는다. */
    SpringSocialClient(AuthProvider provider, ClientRegistration registration,
            SocialDisconnect disconnect, Function<OAuth2User, SocialIdentity> identify) {
        this(provider, registration, disconnect, identify, new OidcUserService());
    }

    /** 제공자별 사용자 정보 조회 기준을 적용하되 서명과 nonce 검증은 동일한 Spring 인증 절차로 처리한다. */
    SpringSocialClient(AuthProvider provider, ClientRegistration registration,
            SocialDisconnect disconnect, Function<OAuth2User, SocialIdentity> identify, OidcUserService users) {
        this.disconnect = disconnect;
        this.provider = provider;
        this.registration = registration;
        this.identify = identify;
        String name = provider.name().toLowerCase(Locale.ROOT);
        URI callback = URI.create(registration.getRedirectUri());
        if (provider == AuthProvider.EMAIL || !name.equals(registration.getRegistrationId())
                || !"https".equals(callback.getScheme()) || callback.getHost() == null
                || !("/api/v1/auth/social/" + name + "/callback").equals(callback.getRawPath())
                || callback.getRawQuery() != null || callback.getRawFragment() != null) {
            throw new IllegalArgumentException("제공자별 HTTPS 복귀 주소가 필요합니다.");
        }
        oidc = registration.getScopes().contains("openid");
        if (oidc && (registration.getProviderDetails().getIssuerUri() == null
                || registration.getProviderDetails().getJwkSetUri() == null)) {
            throw new IllegalArgumentException("OIDC 발급자와 서명 키 조회 주소가 필요합니다.");
        }
        var exchange = new RestClientAuthorizationCodeTokenResponseClient();
        authentication = oidc
                ? new OidcAuthorizationCodeAuthenticationProvider(exchange, users)
                : new OAuth2LoginAuthenticationProvider(exchange, new DefaultOAuth2UserService());
    }

    /** {@inheritDoc} */
    @Override
    public AuthProvider provider() {
        return provider;
    }

    /** {@inheritDoc} */
    @Override
    public URI authorize(String state, Proof proof) {
        return URI.create(request(state, proof, false).getAuthorizationRequestUri());
    }

    /** 구글은 계정 선택과 동의를 다시 받고, 카카오와 네이버는 로그인 화면을 요청한다. */
    @Override
    public URI authorizeWithdrawal(String state, Proof proof) {
        return URI.create(request(state, proof, true).getAuthorizationRequestUri());
    }

    /** 인가 요청 생성과 코드 교환에 동일한 검증값과 서버 설정을 사용한다. */
    private OAuth2AuthorizationRequest request(String state, Proof proof, boolean withdrawal) {
        var request = OAuth2AuthorizationRequest.authorizationCode()
                .clientId(registration.getClientId())
                .authorizationUri(registration.getProviderDetails().getAuthorizationUri())
                .redirectUri(registration.getRedirectUri()).scopes(registration.getScopes()).state(state);
        if (withdrawal) {
            String prompt = provider == AuthProvider.GOOGLE ? "select_account consent" : "login";
            request.additionalParameters(fields -> fields.put("prompt", prompt));
        }
        if (registration.getClientSettings().isRequireProofKey()) {
            request.attributes(fields -> fields.put("code_verifier", proof.verifier()))
                    .additionalParameters(fields -> {
                        fields.put("code_challenge", TokenSecrets.digest(proof.verifier()));
                        fields.put("code_challenge_method", "S256");
                    });
        }
        if (oidc) {
            // Spring은 요청 속성의 원문을 해시한 값과 검증된 ID 토큰의 nonce를 대조한다.
            request.attributes(fields -> fields.put("nonce", proof.nonce()))
                    .additionalParameters(fields -> fields.put("nonce", TokenSecrets.digest(proof.nonce())));
        }
        return request.build();
    }

    /** Spring의 코드 교환과 사용자 조회를 거친 결과만 채택한다. 오류 응답 원문은 전달하지 않는다. */
    @Override
    public SocialIdentity authenticate(String state, Proof proof, String code) {
        try {
            return identify.apply(exchange(state, proof, code, false).getPrincipal());
        } catch (InvalidValueException | IllegalArgumentException invalid) {
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
        }
    }

    /** 재인증에는 ID 토큰의 회원 번호만 사용한다. 외부 토큰은 이 요청의 연결 해제 동작 안에서만 쓴다. */
    @Override
    public Reauthentication reauthenticate(String state, Proof proof, String code) {
        var login = exchange(state, proof, code, true);
        if (!(login.getPrincipal() instanceof OidcUser user)) {
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
        }
        String subject = user.getIdToken().getSubject();
        if (subject == null || subject.isBlank() || subject.indexOf(0) >= 0) {
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
        }
        var identity = new SocialIdentity(provider, subject, null, false);
        String token = login.getAccessToken().getTokenValue();
        return new Reauthentication(identity, () -> disconnect.disconnect(registration, identity, token));
    }

    /** 일반 로그인과 탈퇴 모두 등록된 콜백, PKCE, 서명, 발급자, 대상, nonce 검증을 거친다. */
    private OAuth2LoginAuthenticationToken exchange(String state, Proof proof, String code, boolean withdrawal) {
        var response = OAuth2AuthorizationResponse.success(code).state(state)
                .redirectUri(registration.getRedirectUri()).build();
        var exchange = new OAuth2AuthorizationExchange(request(state, proof, withdrawal), response);
        try {
            var result = authentication.authenticate(new OAuth2LoginAuthenticationToken(registration, exchange));
            if (result instanceof OAuth2LoginAuthenticationToken login && login.isAuthenticated()) {
                return login;
            }
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
        } catch (AuthenticationException | IllegalArgumentException invalid) {
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
        } catch (RestClientException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
