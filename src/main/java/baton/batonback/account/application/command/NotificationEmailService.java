package baton.batonback.account.application.command;

import baton.batonback.account.application.port.EmailResendLimiter;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 소셜 로그인에 사용하는 식별자와 무관하게 본인의 알림 수신 주소를 확인한다. */
@Service
@RequiredArgsConstructor
public class NotificationEmailService {

    private final AccountRepository accounts;
    private final AuthChallengeRepository challenges;
    private final EmailVerificationIssuer issuer;
    private final EmailResendLimiter limiter;
    private final Clock clock;

    /** 확인 대기 주소와 일회용 링크 정보는 조회 응답에 넣지 않는다. */
    public record Status(AuthProvider provider, String email, boolean verified) {
        /** 로그에는 주소를 남기지 않는다. */
        @Override
        public String toString() {
            return "Status[" + provider + ", verified=" + verified + "]";
        }
    }

    /** 현재 저장된 주소와 실제 소유 확인 여부를 구별한다. */
    @Transactional(readOnly = true)
    public Status get(CurrentUser user) {
        var account = accounts.findSocialMember(user.id()).filter(Account::isActiveSocialMember)
                .orElseThrow(NotificationEmailService::forbidden);
        var email = account.email();
        return new Status(account.identity().provider(), email == null ? null : email.value(),
                email != null && account.emailVerifiedAt() != null);
    }

    /** 다른 로그인 수단의 주소인지 조회하지 않는다. 제한된 요청은 기존 링크에 영향을 주지 않는다. */
    @Transactional
    public void request(CurrentUser user, String rawEmail) {
        var errors = new FieldViolations();
        var target = errors.collect("email", () -> new EmailAddress(rawEmail));
        errors.throwIfAny();

        // Redis 응답을 기다리면서 DB 행을 잠그지 않는다. 발급 직전에는 회원 상태를 다시 확인한다.
        accounts.findSocialMember(user.id()).filter(Account::isActiveSocialMember)
                .orElseThrow(NotificationEmailService::forbidden);
        if (!limiter.tryNotificationEmail(user.id(), target, clock.instant())) return;
        var member = lockMember(user);
        issuer.issueNotificationEmail(member, target, clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    /** 본인의 로그인 수단부터 잠근다. 주소 교체와 링크 소비는 함께 성공하거나 함께 취소된다. */
    @Transactional
    public void confirm(CurrentUser user, UUID id, String token) {
        var member = lockMember(user);
        var challenge = challenges.lockById(id)
                .orElseThrow(() -> new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID));
        challenge.confirmNotificationEmail(member, token, clock.instant().truncatedTo(ChronoUnit.MICROS));
        challenges.saveConsumption(challenge);
        accounts.saveNotificationEmail(member);
    }

    /** 가입 인증과 같은 잠금 순서를 사용하고 이메일 회원·운영자의 주소 변경은 허용하지 않는다. */
    private Account lockMember(CurrentUser user) {
        return accounts.lockSocialMember(user.id()).filter(Account::isActiveSocialMember)
                .orElseThrow(NotificationEmailService::forbidden);
    }

    /** 본인의 계정 유형만 확인하며 대상 이메일의 등록 상태는 노출하지 않는다. */
    private static BusinessException forbidden() {
        return new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
    }
}
