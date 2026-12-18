package baton.batonback.account.domain.challenge;

import baton.batonback.account.domain.account.EmailAddress;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 이메일 인증 요청의 처음 상태와 쓸 수 있는 기간을 DB 없이 검사한다.
 */
class AuthChallengeTests {

    private static final Instant NOW = Instant.parse("2026-12-18T09:00:00Z");
    private static final EmailAddress EMAIL = new EmailAddress("owner@example.com");

    /** 새 이메일 인증 요청은 토큰의 해시만 가지고, 실패 횟수는 0이며, 아직 쓰지 않은 상태다. */
    @Test
    void issuedChallengeKeepsOnlyDigest() {
        UUID accountId = UUID.randomUUID();
        UUID identityId = UUID.randomUUID();
        OneTimeSecret secret = OneTimeSecret.generate();

        AuthChallenge challenge = AuthChallenge.issueEmailVerification(UUID.randomUUID(), accountId, identityId,
                EMAIL, secret, NOW);

        assertThat(challenge.accountId()).isEqualTo(accountId);
        assertThat(challenge.identityId()).isEqualTo(identityId);
        assertThat(challenge.purpose()).isEqualTo(ChallengePurpose.EMAIL_VERIFY);
        assertThat(challenge.target()).isEqualTo("owner@example.com");
        assertThat(challenge.secretDigest()).isEqualTo(secret.digest());
        assertThat(challenge.failedAttempts()).isZero();
        assertThat(challenge.createdAt()).isEqualTo(NOW);
        assertThat(challenge.consumedAt()).isNull();
        assertThat(challenge.invalidatedAt()).isNull();
    }

    /** 이메일 인증 링크는 발급한 때부터 24시간 뒤에 만료된다. */
    @Test
    void expiresAfter24Hours() {
        AuthChallenge challenge = issue();

        assertThat(AuthChallenge.EMAIL_VERIFICATION_TTL).isEqualTo(Duration.ofHours(24));
        assertThat(challenge.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
    }

    /** 만료 시각 전까지만 쓸 수 있다. 만료 시각이 된 순간부터는 쓸 수 없다. */
    @Test
    void isUsableOnlyBeforeExpiry() {
        AuthChallenge challenge = issue();
        Instant expiry = NOW.plus(Duration.ofHours(24));

        assertThat(challenge.isUsableAt(NOW)).isTrue();
        assertThat(challenge.isUsableAt(expiry.minusNanos(1))).isTrue();
        assertThat(challenge.isUsableAt(expiry)).isFalse();
        assertThat(challenge.isUsableAt(expiry.plusSeconds(1))).isFalse();
    }

    /** 이미 썼거나 무효화한 인증 요청은 만료 전이어도 쓸 수 없다. */
    @Test
    void consumedOrInvalidatedChallengeIsNotUsable() {
        AuthChallenge issued = issue();
        Instant later = NOW.plusSeconds(60);

        AuthChallenge consumed = restore(issued, later, null);
        AuthChallenge invalidated = restore(issued, null, later);

        assertThat(consumed.isUsableAt(later)).isFalse();
        assertThat(invalidated.isUsableAt(later)).isFalse();
    }

    /** 해시 배열을 밖에서 고쳐도 인증 요청이 가진 해시는 바뀌지 않는다. */
    @Test
    void protectsDigestFromOutsideChange() {
        AuthChallenge challenge = issue();
        byte[] original = challenge.secretDigest();

        challenge.secretDigest()[0] ^= 0x01;

        assertThat(challenge.secretDigest()).isEqualTo(original);
    }

    /**
     * 기준 시각에 발급한 이메일 인증 요청을 만든다.
     *
     * @return 아직 쓰지 않은 인증 요청
     */
    private static AuthChallenge issue() {
        return AuthChallenge.issueEmailVerification(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), EMAIL,
                OneTimeSecret.generate(), NOW);
    }

    /**
     * 발급한 인증 요청에 사용 완료 시각이나 무효화 시각을 넣어 다시 만든다.
     *
     * @param issued 발급한 인증 요청
     * @param consumedAt 사용 완료 시각. 없으면 {@code null}
     * @param invalidatedAt 무효화 시각. 없으면 {@code null}
     * @return 저장소에서 읽은 것과 같은 방식으로 만든 인증 요청
     */
    private static AuthChallenge restore(AuthChallenge issued, Instant consumedAt, Instant invalidatedAt) {
        return AuthChallenge.restore(issued.id(), issued.accountId(), issued.identityId(), issued.purpose(),
                issued.target(), issued.secretDigest(), issued.failedAttempts(), issued.createdAt(),
                issued.expiresAt(), consumedAt, invalidatedAt);
    }
}
