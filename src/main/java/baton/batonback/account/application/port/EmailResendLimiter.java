package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.EmailAddress;

import java.time.Instant;
import java.util.UUID;

/** 인증 메일 발송 횟수를 목적별로 제한한다. 최초 가입 발송에는 적용하지 않는다. */
public interface EmailResendLimiter {

    /** 알림 주소 확인은 요청 회원과 대상 이메일의 발송 한도를 함께 검사한다. */
    boolean tryNotificationEmail(UUID accountId, EmailAddress email, Instant now);

    /** 재설정 메일은 가입 인증과 별도로 센다. */
    boolean tryPasswordReset(EmailAddress email, Instant now, boolean registered);

    /** 가입 인증의 재발송 한도다. */
    boolean tryAcquire(EmailAddress email, Instant now, boolean registered);
}
