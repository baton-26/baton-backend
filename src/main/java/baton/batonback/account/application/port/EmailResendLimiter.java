package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.EmailAddress;

import java.time.Instant;

/** 한 로그인 이메일의 인증 메일 재발송 횟수를 제한한다. 최초 가입 발송에는 적용하지 않는다. */
public interface EmailResendLimiter {

    /** 재설정 메일은 가입 인증과 별도로 센다. */
    boolean tryPasswordReset(EmailAddress email, Instant now, boolean registered);

    /** 가입 인증의 재발송 한도다. */
    boolean tryAcquire(EmailAddress email, Instant now, boolean registered);
}
