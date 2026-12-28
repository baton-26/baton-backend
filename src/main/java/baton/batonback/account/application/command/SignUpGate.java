package baton.batonback.account.application.command;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.shared.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 로그인 수단과 관계없이 공개 가입을 명시적으로 열었는지 검사한다. */
@Component
class SignUpGate {

    private final boolean enabled;

    /** 프론트엔드와 같은 기준으로 소문자 true만 허용한다. */
    SignUpGate(@Value("${baton.signup.enabled:false}") String setting) {
        enabled = "true".equals(setting);
    }

    /** 기존 회원의 로그인에는 영향을 주지 않는다. */
    void requireOpen() {
        if (!enabled) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_SIGNUP_DISABLED);
        }
    }
}
