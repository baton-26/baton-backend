package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.VerificationMailPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 메일 발송을 아직 연결하지 않은 동안 쓰는 임시 구현이다. 메일을 보내지 않고 요청이 왔다는 것만 기록한다.
 *
 * <p>실제 발송(Amazon SES)을 연결하는 작업에서 {@code platform}의 메일 발송을 부르는 구현으로 바꾼다.
 * 그때까지는 가입해도 인증 메일이 가지 않는다.
 */
@Component
class UnconnectedVerificationMailPort implements VerificationMailPort {

    private static final Logger log = LoggerFactory.getLogger(UnconnectedVerificationMailPort.class);

    /**
     * 발송 요청을 받았다는 것만 기록한다. 받는 주소와 토큰은 남기지 않는다.
     *
     * @param mail 받는 사람과 인증 링크에 넣을 값
     */
    @Override
    public void sendEmailVerification(EmailVerificationMail mail) {
        log.warn("메일 발송을 아직 연결하지 않아 인증 메일을 보내지 않았다. challengeId={}", mail.challengeId());
    }
}
