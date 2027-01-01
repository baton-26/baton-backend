package baton.batonback.account.infrastructure.query;

import baton.batonback.account.application.port.LoginQuery;
import java.util.UUID;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 새 슬롯이 요청을 받기 전에 Hibernate가 공통 회원 조회문을 한 번 해석하고 실행하도록 한다. */
@Component
class LoginQueryWarmup implements SmartInitializingSingleton {

    private final LoginQuery loginQuery;
    private final String slot;

    /** 배포 도구가 기동 시 지정한 슬롯과 실제 인증에 사용하는 조회 구현을 받는다. */
    LoginQueryWarmup(LoginQuery loginQuery, @Value("${baton.scheduler.slot:}") String slot) {
        this.loginQuery = loginQuery;
        this.slot = slot;
    }

    /** 웹 서버 시작 전에 실행한다. 조회가 실패하면 기동을 중단해 기존 슬롯이 계속 요청을 받게 한다. */
    @Override
    public void afterSingletonsInstantiated() {
        if ("backend-blue".equals(slot) || "backend-green".equals(slot)) {
            // 실제 회원이나 세션 없이 같은 매개변수형의 조회 계획을 준비한다. 결과는 보관하지 않는다.
            loginQuery.find(UUID.randomUUID());
        }
    }
}
