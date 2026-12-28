package baton.batonback.account.application.command;

import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.account.domain.challenge.EmailVerificationIssued;
import baton.batonback.account.domain.challenge.OneTimeSecret;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/** 가입·재발송·소셜 알림 주소 확인 링크를 요청한 트랜잭션에서 발급한다. */
@Component
class EmailVerificationIssuer {

    private final AuthChallengeRepository challenges;
    private final ApplicationEventPublisher events;

    /** 인증 요청을 저장하고 커밋 뒤에 메일을 보낼 창구를 받는다. */
    EmailVerificationIssuer(AuthChallengeRepository challenges, ApplicationEventPublisher events) {
        this.challenges = challenges;
        this.events = events;
    }

    /** 알림 주소가 달라도 인증 링크는 반드시 로그인 주소로 보낸다. */
    void issue(Account account, Instant now) {
        EmailAddress loginEmail = new EmailAddress(account.identity().providerSubject());
        OneTimeSecret secret = OneTimeSecret.generate();
        AuthChallenge challenge = AuthChallenge.issueEmailVerification(UUID.randomUUID(), account.id(),
                account.identity().id(), loginEmail, secret, now);
        saveAndSend(challenge, secret);
    }

    /** 새 링크를 발급할 때만 이전 수신 주소 요청을 닫는다. 가입 인증과 재설정 요청은 유지한다. */
    void issueNotificationEmail(Account account, EmailAddress email, Instant now) {
        var secret = OneTimeSecret.generate();
        var challenge = AuthChallenge.issueNotificationEmail(account, email, secret, now);
        challenges.invalidateNotificationEmails(account.identity().id(), now);
        saveAndSend(challenge, secret);
    }

    /** 커밋에 성공한 요청만 기존 인증 메일 발송기로 전달한다. */
    private void saveAndSend(AuthChallenge challenge, OneTimeSecret secret) {
        challenges.add(challenge);

        // 원문을 저장하지 않으므로 메모리 이벤트로만 전달한다. 롤백되면 발송되지 않는다.
        events.publishEvent(new EmailVerificationIssued(challenge.id(), secret));
    }
}
