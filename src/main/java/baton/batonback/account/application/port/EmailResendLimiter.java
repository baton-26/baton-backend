package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.EmailAddress;

import java.time.Instant;

/** 한 로그인 이메일의 인증 메일 재발송 횟수를 제한한다. 최초 가입 발송에는 적용하지 않는다. */
public interface EmailResendLimiter {

    /** 등록된 로그인 주소에 한해 1분과 최근 24시간 한도를 동시에 검사하고 허용한 요청을 센다. */
    boolean tryAcquire(EmailAddress email, Instant now, boolean registered);
}
