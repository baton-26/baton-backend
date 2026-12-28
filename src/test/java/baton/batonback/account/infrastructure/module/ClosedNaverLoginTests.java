package baton.batonback.account.infrastructure.module;

import org.junit.jupiter.api.AfterAll;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.bean.override.convention.TestBean;

/** 가입이 닫힌 경우에도 네이버 인증을 검증하고 기존 회원의 로그인만 허용한다. */
@SpringBootTest(properties = {"BATON_NAVER_ENABLED=true", "baton.signup.enabled=false"})
class ClosedNaverLoginTests extends ClosedOidcLoginSupport {

    private static final LocalOidcProvider NAVER = new LocalOidcProvider("naver");

    @TestBean(name = "naverRegistration", methodName = "localNaver", enforceOverride = true)
    private ClientRegistration naver;

    /** 가입 허용 테스트와 별도 서버에서 네이버 인증을 처리한다. */
    ClosedNaverLoginTests() {
        super(NAVER);
    }

    /** 서버 간 통신을 로컬로 제한한다. */
    static ClientRegistration localNaver() throws Exception {
        return NAVER.start(new NaverLoginConfiguration().naverRegistration("local-naver", "naver-test-only"));
    }

    /** 테스트에서 생성한 서버를 종료한다. */
    @AfterAll
    static void closeProvider() {
        NAVER.close();
    }
}
