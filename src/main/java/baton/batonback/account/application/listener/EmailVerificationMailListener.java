package baton.batonback.account.application.listener;

import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.VerificationMailPort;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.account.domain.challenge.EmailVerificationIssued;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.util.Optional;

/**
 * 이메일 인증 요청이 저장된 뒤 인증 메일 발송을 요청한다.
 *
 * <p>가입과 재발송 트랜잭션이 커밋된 뒤에만 실행한다. 인증 링크 저장이 취소되면 메일을 보내지 않는다.
 */
@Component
class EmailVerificationMailListener {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationMailListener.class);

    private final AuthChallengeRepository challenges;
    private final VerificationMailPort mailPort;
    private final Clock clock;

    /**
     * @param challenges 일회성 인증 요청 저장소
     * @param mailPort 인증 메일 발송을 요청하는 창구
     * @param clock 현재 시각을 주는 시계
     */
    EmailVerificationMailListener(AuthChallengeRepository challenges, VerificationMailPort mailPort, Clock clock) {
        this.challenges = challenges;
        this.mailPort = mailPort;
        this.clock = clock;
    }

    /**
     * 저장된 인증 요청을 읽어 인증 메일 발송을 요청한다.
     *
     * <p>이벤트에서는 토큰 원문만 쓰고, 받는 주소와 만료 시각은 저장된 인증 요청에서 읽는다.
     * 발송 요청이 실패해도 예외를 밖으로 내지 않는다. 가입은 이미 끝났고, 회원은 인증 메일을
     * 다시 받을 수 있다. 실패 로그에는 주소와 토큰이 섞일 수 있는 예외 메시지를 남기지 않는다.
     *
     * @param event 발급한 인증 요청 ID와 토큰 원문
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void requestVerificationMail(EmailVerificationIssued event) {
        try {
            Optional<AuthChallenge> found = challenges.findById(event.challengeId());
            if (found.isEmpty() || !found.get().isUsableAt(clock.instant())) {
                return;
            }
            AuthChallenge challenge = found.get();
            mailPort.sendEmailVerification(new EmailVerificationMail(challenge.id(),
                    new EmailAddress(challenge.target()), event.secret(), challenge.expiresAt(), challenge.purpose()));
        } catch (RuntimeException exception) {
            log.warn("인증 메일 발송 요청에 실패했다. challengeId={}, 예외 종류={}",
                    event.challengeId(), exception.getClass().getName());
        }
    }
}
