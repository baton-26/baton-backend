package baton.batonback.account.domain.challenge;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.AccountStatus;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordHash;
import baton.batonback.shared.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DB 없이 인증 링크가 발급 당시 회원과 로그인 주소에만 유효한지 검사한다. */
class EmailVerificationTests {

    private static final Instant NOW = Instant.parse("2026-12-18T15:00:00Z");
    private static final EmailAddress EMAIL = new EmailAddress("owner@example.com");

    private final Account account = Account.signUpWithEmail(UUID.randomUUID(), UUID.randomUUID(), AccountRole.OWNER,
            EMAIL, new PasswordHash("test-hash"), NOW);
    private final OneTimeSecret secret = OneTimeSecret.generate();

    /** 만료 직전의 링크도 한 번만 소비하며 인증 후에는 다른 링크도 받을 수 없다. */
    @Test
    void consumesOnlyOnceBeforeExpiry() {
        AuthChallenge challenge = issue();
        Instant now = challenge.expiresAt().minusNanos(1);
        challenge.consumeEmailVerification(account, secret.value(), now);
        assertThat(challenge.consumedAt()).isEqualTo(now);
        assertThatThrownBy(() -> challenge.consumeEmailVerification(account, secret.value(), now))
                .isInstanceOf(BusinessException.class);

        account.verifyEmail(now);
        assertThat(account.canVerifyEmail()).isFalse();
        assertThat(account.identity().verifiedAt()).isEqualTo(now);
        assertThat(account.emailVerifiedAt()).isEqualTo(now);
        assertThatThrownBy(() -> account.verifyEmail(now.plusSeconds(1))).isInstanceOf(BusinessException.class);
        assertThat(account.identity().verifiedAt()).isEqualTo(now);
    }

    /** 목적, 회원, 로그인 수단, 대상 주소를 각각 바꿔도 같은 오류를 내고 요청은 남긴다. */
    @Test
    void refusesWrongPurposeOrTarget() {
        UUID accountId = account.id();
        UUID identityId = account.identity().id();
        assertRejected(AuthChallenge.restore(UUID.randomUUID(), accountId, identityId, ChallengePurpose.PASSWORD_RESET,
                EMAIL.value(), secret.digest(), 0, NOW, NOW.plusSeconds(60), null, null), secret.value(), NOW);
        assertRejected(AuthChallenge.issueEmailVerification(UUID.randomUUID(), UUID.randomUUID(), identityId, EMAIL,
                secret, NOW), secret.value(), NOW);
        assertRejected(AuthChallenge.issueEmailVerification(UUID.randomUUID(), accountId, UUID.randomUUID(), EMAIL,
                secret, NOW), secret.value(), NOW);
        assertRejected(AuthChallenge.issueEmailVerification(UUID.randomUUID(), accountId, identityId,
                new EmailAddress("other@example.com"), secret, NOW), secret.value(), NOW);
    }

    /** 토큰이 다르거나 짧고 긴 경우, 이미 무효화한 경우, 정확히 만료 시각인 경우를 거절한다. */
    @Test
    void rejectsBadTokenInvalidationAndExpiry() {
        AuthChallenge challenge = issue();
        assertRejected(challenge, OneTimeSecret.generate().value(), NOW);
        assertRejected(challenge, secret.value().substring(1), NOW);
        assertRejected(challenge, secret.value() + "X", NOW);
        assertRejected(challenge, secret.value(), challenge.expiresAt());
        AuthChallenge invalidated = AuthChallenge.restore(challenge.id(), account.id(), account.identity().id(),
                ChallengePurpose.EMAIL_VERIFY, EMAIL.value(), secret.digest(), 0, NOW, challenge.expiresAt(), null, NOW);
        assertRejected(invalidated, secret.value(), NOW);
    }

    /** 정지되거나 탈퇴한 회원은 인증할 수 없으며 알림 주소가 없는 회원은 로그인 주소만 인증한다. */
    @Test
    void respectsStatusAndOptionalNotificationEmail() {
        for (AccountStatus status : new AccountStatus[] {AccountStatus.SUSPENDED, AccountStatus.WITHDRAWN}) {
            Account inactive = restore(status);
            assertThat(inactive.canVerifyEmail()).isFalse();
            assertThatThrownBy(() -> inactive.verifyEmail(NOW)).isInstanceOf(BusinessException.class);
        }
        Account active = restore(AccountStatus.ACTIVE);
        active.verifyEmail(NOW);
        assertThat(active.identity().isVerified()).isTrue();
        assertThat(active.emailVerifiedAt()).isNull();
    }

    /** 알림 이메일을 등록하지 않은 회원 상태를 복원한다. */
    private Account restore(AccountStatus status) {
        return Account.restore(account.id(), account.role(), status, null, null, true, true, true,
                1, NOW, NOW, account.identity());
    }

    /** 현재 회원과 로그인 수단에 맞는 인증 요청을 발급한다. */
    private AuthChallenge issue() {
        return AuthChallenge.issueEmailVerification(UUID.randomUUID(), account.id(), account.identity().id(),
                EMAIL, secret, NOW);
    }

    /** 실패한 인증은 링크나 로그인 수단을 바꾸지 않는다. */
    private void assertRejected(AuthChallenge challenge, String token, Instant now) {
        assertThatThrownBy(() -> challenge.consumeEmailVerification(account, token, now))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID));
        assertThat(challenge.consumedAt()).isNull();
        assertThat(account.canVerifyEmail()).isTrue();
    }
}
