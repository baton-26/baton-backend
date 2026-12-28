package baton.batonback.account.infrastructure.module;

import baton.batonback.account.domain.account.SocialIdentity;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** 탈퇴 커밋 직후 고정된 제공자 주소에 한 번만 연결 해제를 요청한다. */
class SocialDisconnect {

    private final RestClient http;

    /** 응답 지연을 제한하고 리다이렉트로 인증 정보가 다른 호스트로 전달되지 않도록 한다. */
    SocialDisconnect() {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(5));
        http = RestClient.builder().requestFactory(factory).build();
    }

    /** 같은 요청을 외부 호출 없이 검증할 때 사용하는 전송 창구다. */
    SocialDisconnect(RestClient http) {
        this.http = http;
    }

    /** 매번 재인증으로 얻은 접근 토큰만 사용한다. URL에 토큰을 넣지 않는다. */
    void disconnect(ClientRegistration registration, SocialIdentity identity, String accessToken) {
        switch (identity.provider()) {
            case GOOGLE -> revoke("https://oauth2.googleapis.com/revoke", accessToken, null);
            case NAVER -> revoke("https://nid.naver.com/oauth2/revoke", accessToken, registration);
            case KAKAO -> unlinkKakao(identity.subject(), accessToken);
            case EMAIL -> throw new IllegalArgumentException("소셜 제공자가 필요합니다.");
        }
    }

    /** 구글은 토큰만, 네이버 OIDC는 클라이언트 인증 정보도 폼 본문에 담는다. */
    private void revoke(String endpoint, String token, ClientRegistration naver) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("token", token);
        if (naver != null) {
            form.add("token_type_hint", "access_token");
            form.add("client_id", naver.getClientId());
            form.add("client_secret", naver.getClientSecret());
        }
        var response = http.post().uri(endpoint).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form).retrieve().toBodilessEntity();
        if (response.getStatusCode() != HttpStatus.OK) {
            throw new IllegalStateException("토큰 폐기 결과를 확인하지 못했습니다.");
        }
    }

    /** 관리자 키 없이 본인의 접근 토큰을 쓰고 응답의 회원 번호까지 대조한다. */
    private void unlinkKakao(String subject, String token) {
        var response = http.post().uri("https://kapi.kakao.com/v1/user/unlink")
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).retrieve().toEntity(JsonNode.class);
        var body = response.getBody();
        if (response.getStatusCode() != HttpStatus.OK || body == null || !body.path("id").isIntegralNumber()
                || !subject.equals(body.path("id").asString())) {
            throw new IllegalStateException("카카오 연결 해제 결과를 확인하지 못했습니다.");
        }
    }
}
