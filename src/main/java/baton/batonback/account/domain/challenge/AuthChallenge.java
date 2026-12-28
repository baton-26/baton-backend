package baton.batonback.account.domain.challenge;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.shared.BusinessException;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 일회성 인증 요청 한 건이다. 이메일 소유 확인이나 비밀번호 재설정처럼 한 번만 쓰는 링크 하나에 해당한다.
 *
 * <p>비밀값은 해시만 가진다. 사용 완료, 무효화, 만료 가운데 하나라도 해당하면 더 쓸 수 없다.
 */
public final class AuthChallenge {

    /** 이메일 인증 링크의 유효 시간 */
    public static final Duration EMAIL_VERIFICATION_TTL = Duration.ofHours(24);

    /** 알림 메일의 목적과 대상을 발급 시 고정한다. 현재 인증 주소는 건드리지 않는다. */
    public static AuthChallenge issueNotificationEmail(Account owner, EmailAddress email, OneTimeSecret secret,
            Instant now) {
        if (!owner.isActiveSocialMember()) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID);
        }
        return new AuthChallenge(UUID.randomUUID(), owner.id(), owner.identity().id(),
                ChallengePurpose.NOTIFICATION_EMAIL_VERIFY, email.value(), secret.digest(), 0, now,
                now.plus(EMAIL_VERIFICATION_TTL), null, null);
    }

    /** 로그인한 본인과 목적을 대조한 다음 발급 시점에 저장한 주소로만 확인한다. */
    public void confirmNotificationEmail(Account owner, String token, Instant now) {
        if (purpose != ChallengePurpose.NOTIFICATION_EMAIL_VERIFY || !isUsableAt(now)
                || !owner.id().equals(accountId) || !owner.identity().id().equals(identityId)
                || !OneTimeSecret.matches(token, secretDigest)) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID);
        }
        owner.verifyNotificationEmail(new EmailAddress(target), now);
        consumedAt = now;
    }

    /** 재설정 링크의 대상은 회원이 인증한 로그인 수단이다. */
    public static AuthChallenge issuePasswordReset(Account owner, OneTimeSecret secret, Instant now) {
        if (!owner.canResetPassword()) {
            throw new BusinessException(AccountErrorCode.AUTH_RESET_INVALID);
        }
        return new AuthChallenge(UUID.randomUUID(), owner.id(), owner.identity().id(), ChallengePurpose.PASSWORD_RESET,
                owner.identity().providerSubject(), secret.digest(), 0, now, now.plus(Duration.ofMinutes(30)), null, null);
    }

    /** 회원, 로그인 수단, 이메일, 발급 목적, 기한, 일회성 비밀값을 모두 검사한다. */
    public void consumePasswordReset(Account account, String token, Instant now) {
        if (purpose != ChallengePurpose.PASSWORD_RESET || !isUsableAt(now)
                || !account.canResetPassword() || !account.id().equals(accountId)
                || !account.identity().id().equals(identityId)
                || !account.identity().providerSubject().equals(target)
                || !OneTimeSecret.matches(token, secretDigest)) {
            throw new BusinessException(AccountErrorCode.AUTH_RESET_INVALID);
        }
        consumedAt = now;
    }

    private final UUID id;
    private final UUID accountId;
    private final UUID identityId;
    private final ChallengePurpose purpose;
    private final String target;
    private final byte[] secretDigest;
    private final int failedAttempts;
    private final Instant createdAt;
    private final Instant expiresAt;
    private Instant consumedAt;
    private final Instant invalidatedAt;

    /**
     * @param id 인증 요청 ID
     * @param accountId 요청한 회원 ID
     * @param identityId 대상 로그인 수단 ID
     * @param purpose 인증 목적
     * @param target 인증 대상. 이메일 인증은 그 이메일 주소
     * @param secretDigest 일회성 비밀값의 해시
     * @param failedAttempts 틀린 비밀값으로 시도한 횟수
     * @param createdAt 발급 시각
     * @param expiresAt 만료 시각
     * @param consumedAt 사용 완료 시각. 아직 쓰지 않았으면 {@code null}
     * @param invalidatedAt 무효화 시각. 무효화하지 않았으면 {@code null}
     */
    private AuthChallenge(UUID id, UUID accountId, UUID identityId, ChallengePurpose purpose, String target,
            byte[] secretDigest, int failedAttempts, Instant createdAt, Instant expiresAt, Instant consumedAt,
            Instant invalidatedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.accountId = accountId;
        this.identityId = identityId;
        this.purpose = Objects.requireNonNull(purpose, "purpose");
        this.target = Objects.requireNonNull(target, "target");
        this.secretDigest = Objects.requireNonNull(secretDigest, "secretDigest").clone();
        this.failedAttempts = failedAttempts;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        this.consumedAt = consumedAt;
        this.invalidatedAt = invalidatedAt;
    }

    /**
     * 가입한 이메일의 소유를 확인하는 인증 요청을 새로 발급한다. 발급한 때부터 24시간 동안 쓸 수 있다.
     *
     * @param id 새 인증 요청 ID
     * @param accountId 가입한 회원 ID
     * @param identityId 확인할 이메일 로그인 수단 ID
     * @param email 확인할 이메일
     * @param secret 메일로 보낼 일회성 비밀값. 해시만 보관한다
     * @param now 발급 시각
     * @return 아직 쓰지 않은 이메일 인증 요청
     */
    public static AuthChallenge issueEmailVerification(UUID id, UUID accountId, UUID identityId, EmailAddress email,
            OneTimeSecret secret, Instant now) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(identityId, "identityId");
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(secret, "secret");
        Objects.requireNonNull(now, "now");
        return new AuthChallenge(id, accountId, identityId, ChallengePurpose.EMAIL_VERIFY, email.value(),
                secret.digest(), 0, now, now.plus(EMAIL_VERIFICATION_TTL), null, null);
    }

    /**
     * 저장된 값으로 인증 요청을 다시 만든다. 저장소가 DB에서 읽은 값을 옮길 때만 쓴다.
     *
     * @param id 인증 요청 ID
     * @param accountId 요청한 회원 ID
     * @param identityId 대상 로그인 수단 ID
     * @param purpose 인증 목적
     * @param target 인증 대상
     * @param secretDigest 일회성 비밀값의 해시
     * @param failedAttempts 틀린 비밀값으로 시도한 횟수
     * @param createdAt 발급 시각
     * @param expiresAt 만료 시각
     * @param consumedAt 사용 완료 시각
     * @param invalidatedAt 무효화 시각
     * @return 저장된 상태 그대로의 인증 요청
     */
    public static AuthChallenge restore(UUID id, UUID accountId, UUID identityId, ChallengePurpose purpose,
            String target, byte[] secretDigest, int failedAttempts, Instant createdAt, Instant expiresAt,
            Instant consumedAt, Instant invalidatedAt) {
        return new AuthChallenge(id, accountId, identityId, purpose, target, secretDigest, failedAttempts,
                createdAt, expiresAt, consumedAt, invalidatedAt);
    }

    /**
     * 지금 이 인증 요청을 쓸 수 있는지 알려 준다.
     *
     * @param now 현재 시각
     * @return 쓰지 않았고, 무효화되지 않았고, 만료 시각 전이면 {@code true}
     */
    public boolean isUsableAt(Instant now) {
        return consumedAt == null && invalidatedAt == null && now.isBefore(expiresAt);
    }

    /**
     * 현재 로그인 이메일에 발급된 링크인지 확인하고 한 번만 소비한다.
     * 같은 회원의 비밀번호 재설정 링크나 과거 이메일의 링크로는 인증할 수 없다.
     */
    public void consumeEmailVerification(Account account, String token, Instant now) {
        if (purpose != ChallengePurpose.EMAIL_VERIFY || !isUsableAt(now)
                || !account.canVerifyEmail() || !account.id().equals(accountId)
                || !account.identity().id().equals(identityId)
                || !account.identity().providerSubject().equals(target)
                || !OneTimeSecret.matches(token, secretDigest)) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID);
        }
        consumedAt = now;
    }

    /**
     * 인증 요청 ID를 반환한다.
     *
     * @return 인증 요청 ID
     */
    public UUID id() {
        return id;
    }

    /**
     * 요청한 회원 ID를 반환한다.
     *
     * @return 회원 ID. 회원 없이 만든 요청은 {@code null}
     */
    public UUID accountId() {
        return accountId;
    }

    /**
     * 대상 로그인 수단 ID를 반환한다.
     *
     * @return 로그인 수단 ID. 로그인 수단 없이 만든 요청은 {@code null}
     */
    public UUID identityId() {
        return identityId;
    }

    /**
     * 인증 목적을 반환한다.
     *
     * @return 인증 목적
     */
    public ChallengePurpose purpose() {
        return purpose;
    }

    /**
     * 인증 대상을 반환한다.
     *
     * @return 이메일 인증은 그 이메일 주소
     */
    public String target() {
        return target;
    }

    /**
     * 일회성 비밀값의 해시를 반환한다.
     *
     * @return 해시의 사본
     */
    public byte[] secretDigest() {
        return secretDigest.clone();
    }

    /**
     * 틀린 비밀값으로 시도한 횟수를 반환한다.
     *
     * @return 0 이상의 값
     */
    public int failedAttempts() {
        return failedAttempts;
    }

    /**
     * 발급 시각을 반환한다.
     *
     * @return 발급 시각
     */
    public Instant createdAt() {
        return createdAt;
    }

    /**
     * 만료 시각을 반환한다.
     *
     * @return 만료 시각
     */
    public Instant expiresAt() {
        return expiresAt;
    }

    /**
     * 사용 완료 시각을 반환한다.
     *
     * @return 사용 완료 시각. 아직 쓰지 않았으면 {@code null}
     */
    public Instant consumedAt() {
        return consumedAt;
    }

    /**
     * 무효화 시각을 반환한다.
     *
     * @return 무효화 시각. 무효화하지 않았으면 {@code null}
     */
    public Instant invalidatedAt() {
        return invalidatedAt;
    }
}
