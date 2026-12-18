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

/** 최초 가입과 재발송에서 같은 방식으로 링크를 발급한다. 호출한 쪽의 트랜잭션에 참여한다. */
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
        challenges.add(challenge);

        // 원문을 저장하지 않으므로 메모리 이벤트로만 전달한다. 롤백되면 발송되지 않는다.
        events.publishEvent(new EmailVerificationIssued(challenge.id(), secret));
    }
}
