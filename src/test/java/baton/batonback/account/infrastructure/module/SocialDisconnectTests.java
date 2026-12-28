package baton.batonback.account.infrastructure.module;

import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 세 제공자에게 보내는 요청을 네트워크 직전에 가로채 URL과 인증 정보 전달 방식을 검사한다. */
class SocialDisconnectTests {

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SocialDisconnect disconnect = new SocialDisconnect(builder.build());

    /** 구글 토큰은 폼으로만 전달한다. */
    @Test
    void postsGoogleToken() {
        var registration = new GoogleLoginConfiguration().googleRegistration("local", "local-only");
        server.expect(requestTo("https://oauth2.googleapis.com/revoke")).andExpect(method(HttpMethod.POST))
                .andExpect(headerDoesNotExist("Authorization"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("token=local%2Btest")).andRespond(withSuccess());
        disconnect.disconnect(registration, new SocialIdentity(AuthProvider.GOOGLE, "user", null, false), "local+test");
        server.verify();
    }

    /** 네이버 OIDC 폐기 주소와 폼 기반 클라이언트 인증을 사용한다. */
    @Test
    void postsNaverClientCredentialsOnlyInBody() {
        var registration = new NaverLoginConfiguration().naverRegistration("local", "test+only");
        server.expect(requestTo("https://nid.naver.com/oauth2/revoke")).andExpect(method(HttpMethod.POST))
                .andExpect(headerDoesNotExist("Authorization"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("token=local&token_type_hint=access_token&client_id=local&client_secret=test%2Bonly"))
                .andRespond(withSuccess());
        disconnect.disconnect(registration, new SocialIdentity(AuthProvider.NAVER, "user", null, false), "local");
        server.verify();
    }

    /** 카카오는 관리자 키 없이 본인의 접근 토큰만 보내고 반환된 식별자를 확인한다. */
    @Test
    void checksKakaoUnlinkSubject() {
        var registration = new KakaoLoginConfiguration().kakaoRegistration("local", "local-only");
        var identity = new SocialIdentity(AuthProvider.KAKAO, "12345678901", null, false);
        for (String response : new String[]{"{\"id\":12345678901}", "{\"id\":3}", "{}"}) {
            server.expect(requestTo("https://kapi.kakao.com/v1/user/unlink")).andExpect(method(HttpMethod.POST))
                    .andExpect(header("Authorization", "Bearer local")).andExpect(content().string(""))
                    .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        }
        disconnect.disconnect(registration, identity, "local");
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> disconnect.disconnect(registration, identity, "local"))
                    .isInstanceOf(IllegalStateException.class);
        }
        server.verify();
    }

    /** 리다이렉트·장애 응답은 해제 완료로 간주하지 않는다. */
    @Test
    void rejectsRedirectOrServerError() {
        var registration = new GoogleLoginConfiguration().googleRegistration("local", "local-only");
        var identity = new SocialIdentity(AuthProvider.GOOGLE, "user", null, false);
        server.expect(requestTo("https://oauth2.googleapis.com/revoke")).andRespond(withStatus(HttpStatus.FOUND));
        server.expect(requestTo("https://oauth2.googleapis.com/revoke")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> disconnect.disconnect(registration, identity, "local"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> disconnect.disconnect(registration, identity, "local"))
                .isInstanceOf(RestClientException.class);
        server.verify();
    }
}
