package baton.batonback.account.application.command;

import baton.batonback.account.application.port.EmailResendLimiter;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.shared.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** 이메일 인증 완료와 재발송을 처리한다. 두 경로 모두 같은 로그인 수단을 먼저 잠근다. */
@Service
public class EmailVerificationService {

    private final AccountRepository accounts;
    private final AuthChallengeRepository challenges;
    private final EmailVerificationIssuer issuer;
    private final EmailResendLimiter limiter;
    private final Clock clock;

    /** 인증 대상과 요청 저장소, 발급·재발송 제한 처리, 현재 시각을 주는 시계를 받는다. */
    EmailVerificationService(AccountRepository accounts, AuthChallengeRepository challenges,
            EmailVerificationIssuer issuer, EmailResendLimiter limiter, Clock clock) {
        this.accounts = accounts;
        this.challenges = challenges;
        this.issuer = issuer;
        this.limiter = limiter;
        this.clock = clock;
    }

    /** 하나의 링크만 소비하고 나머지 링크 무효화와 회원의 인증 완료를 함께 커밋한다. */
    @Transactional
    public void confirm(UUID challengeId, String token) {
        Account account = accounts.lockForEmailVerification(challengeId)
                .orElseThrow(EmailVerificationService::invalidLink);
        AuthChallenge challenge = challenges.lockById(challengeId)
                .orElseThrow(EmailVerificationService::invalidLink);

        // 잠금을 기다리는 동안 만료될 수 있으므로 잠금을 얻은 뒤의 시각을 사용한다.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        challenge.consumeEmailVerification(account, token, now);
        account.verifyEmail(now);
        challenges.saveEmailVerification(challenge);
        accounts.saveEmailVerification(account);
    }

    /** 재발송 가능한 회원에게만 새 링크를 발급한다. 기존 링크는 최초 인증 성공 전까지 유지한다. */
    @Transactional
    public void resend(String rawEmail) {
        FieldViolations violations = new FieldViolations();
        EmailAddress email = violations.collect("email", () -> new EmailAddress(rawEmail));
        violations.throwIfAny();

        // 외부 저장소의 응답을 기다리며 DB 행을 잠그지 않는다. 발급 직전에 잠그고 자격을 다시 확인한다.
        boolean registered = accounts.existsByLoginEmail(email);
        if (!limiter.tryAcquire(email, clock.instant(), registered)) {
            return;
        }
        accounts.lockByLoginEmail(email)
                .filter(Account::canVerifyEmail)
                .ifPresent(account -> issuer.issue(account, clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    /** 존재하지 않는 요청도 사용할 수 없는 링크와 같은 오류로 처리한다. */
    private static BusinessException invalidLink() {
        return new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID);
    }
}
