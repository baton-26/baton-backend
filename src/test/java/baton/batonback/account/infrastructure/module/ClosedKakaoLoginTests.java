package baton.batonback.account.infrastructure.module;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.bean.override.convention.TestBean;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입이 닫힌 경우에도 카카오 인증을 검증하고 기존 회원의 로그인만 허용한다. */
@SpringBootTest(properties = {"BATON_KAKAO_ENABLED=true", "baton.signup.enabled=false"})
class ClosedKakaoLoginTests extends OidcLoginApiSupport {

    private static final LocalOidcProvider KAKAO = new LocalOidcProvider("kakao");

    @TestBean(name = "kakaoRegistration", methodName = "localKakao", enforceOverride = true)
    private ClientRegistration kakao;

    /** 가입 허용 테스트와 별도 서버에서 카카오 인증을 처리한다. */
    ClosedKakaoLoginTests() {
        super(KAKAO);
    }

    /** 서버 간 통신을 로컬로 제한한다. */
    static ClientRegistration localKakao() throws Exception {
        return KAKAO.start(new KakaoLoginConfiguration().kakaoRegistration("local-kakao", "kakao-test-only"));
    }

    /** 테스트에서 생성한 서버를 종료한다. */
    @AfterAll
    static void closeProvider() {
        KAKAO.close();
    }

    /** 미가입자에게 임시 가입 쿠키를 주지 않으며 기존 회원은 동일한 계정으로 로그인한다. */
    @Test
    void onlyExistingMembersCanSignIn() throws Exception {
        UUID id = member("OWNER");
        String subject = UUID.randomUUID().toString();
        db.update("update auth_identity set provider='KAKAO',provider_subject=?,password_hash=null where account_id=?",
                subject, id);
        var unknown = begin();
        mvc.perform(callback(unknown, claims(unknown, "unknown"), provider.key))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SIGNUP_DISABLED"))
                .andExpect(header().doesNotExist("Set-Cookie"));

        var known = begin();
        var response = mvc.perform(callback(known, claims(known, subject), provider.key))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-login"))
                .andReturn().getResponse();
        mvc.perform(get("/api/v1/auth/me").cookie(response.getCookie(ACCESS)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()));
    }
}
