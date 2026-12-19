package baton.batonback.account.application.command;

import baton.batonback.account.application.port.EmailResendLimiter;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordHash;
import baton.batonback.account.domain.account.PasswordPolicy;
import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.account.domain.challenge.EmailVerificationIssued;
import baton.batonback.account.domain.challenge.OneTimeSecret;
import baton.batonback.shared.BusinessException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 로그인 수단을 기준으로 발급과 완료 순서를 정하고 모든 기존 기기를 한 번에 무효화한다. */
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private final AccountRepository accounts;
    private final AuthChallengeRepository challenges;
    private final EmailResendLimiter limiter;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 가입 여부와 발급 제한 여부를 외부에 알려 주지 않는다. */
    @Transactional
    public void request(String rawEmail) {
        var errors = new FieldViolations();
        EmailAddress email = errors.collect("email", () -> new EmailAddress(rawEmail));
        errors.throwIfAny();
        if (!limiter.tryPasswordReset(email, clock.instant(), accounts.existsByLoginEmail(email))) {
            return;
        }
        accounts.lockByLoginEmail(email).filter(Account::canResetPassword).ifPresent(account -> {
            var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            var secret = OneTimeSecret.generate();
            var link = AuthChallenge.issuePasswordReset(account, secret, now);
            challenges.add(link);
            events.publishEvent(new EmailVerificationIssued(link.id(), secret));
        });
    }

    /** 동시 요청은 같은 로그인 수단을 먼저 잠근다. 링크와 비밀번호 변경은 함께 커밋한다. */
    @Transactional
    public void confirm(UUID id, String token, String password) {
        var errors = new FieldViolations();
        errors.check("password", () -> PasswordPolicy.check(password));
        errors.throwIfAny();
        Account owner = accounts.lockForChallenge(id).orElseThrow(this::invalid);
        AuthChallenge link = challenges.lockById(id).orElseThrow(this::invalid);
        link.consumePasswordReset(owner, token, clock.instant().truncatedTo(ChronoUnit.MICROS));
        owner.resetPassword(new PasswordHash(encoder.encode(password)));
        accounts.savePassword(owner);
        challenges.saveConsumption(link);
    }

    /** 만료, 재사용, 잘못된 대상은 같은 안내로 처리한다. */
    private BusinessException invalid() {
        return new BusinessException(AccountErrorCode.AUTH_RESET_INVALID);
    }
}
