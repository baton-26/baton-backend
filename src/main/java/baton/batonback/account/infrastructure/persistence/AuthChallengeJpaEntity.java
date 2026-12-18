package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.challenge.ChallengePurpose;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code auth_challenge} 테이블의 한 줄, 곧 일회성 인증 요청 한 건이다.
 *
 * <p>회원과 로그인 수단은 연관 관계가 아니라 ID 값으로만 가리킨다.
 */
@Entity
@Table(name = "auth_challenge")
public class AuthChallengeJpaEntity {

    /** 인증 요청 ID */
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** 요청한 회원 ID */
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    /** 대상 로그인 수단 ID */
    @Column(name = "identity_id", updatable = false)
    private UUID identityId;

    /** 인증 목적 */
    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, updatable = false)
    private ChallengePurpose purpose;

    /** 인증 대상. 이메일 인증은 그 이메일 주소다. */
    @Column(name = "target", nullable = false, updatable = false)
    private String target;

    /** 일회성 비밀값의 해시. 원문은 저장하지 않는다. */
    @Column(name = "secret_digest", nullable = false, updatable = false)
    private byte[] secretDigest;

    /** 틀린 비밀값으로 시도한 횟수 */
    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    /** 발급 시각 */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** 만료 시각 */
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** 사용 완료 시각 */
    @Column(name = "consumed_at")
    private Instant consumedAt;

    /** 무효화 시각 */
    @Column(name = "invalidated_at")
    private Instant invalidatedAt;

    /** JPA가 조회 결과를 담을 때 쓰는 생성자다. 코드에서 직접 부르지 않는다. */
    protected AuthChallengeJpaEntity() {
    }

    /** 검증된 요청의 사용 완료 시각을 반영한다. */
    void updateConsumedAt(Instant consumedAt) {
        this.consumedAt = consumedAt;
    }

    /**
     * 인증 요청을 저장할 줄을 만든다.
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
     */
    AuthChallengeJpaEntity(UUID id, UUID accountId, UUID identityId, ChallengePurpose purpose, String target,
            byte[] secretDigest, int failedAttempts, Instant createdAt, Instant expiresAt, Instant consumedAt,
            Instant invalidatedAt) {
        this.id = id;
        this.accountId = accountId;
        this.identityId = identityId;
        this.purpose = purpose;
        this.target = target;
        this.secretDigest = secretDigest;
        this.failedAttempts = failedAttempts;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.consumedAt = consumedAt;
        this.invalidatedAt = invalidatedAt;
    }

    /**
     * 인증 요청 ID를 반환한다.
     *
     * @return 인증 요청 ID
     */
    UUID getId() {
        return id;
    }

    /**
     * 요청한 회원 ID를 반환한다.
     *
     * @return 회원 ID
     */
    UUID getAccountId() {
        return accountId;
    }

    /**
     * 대상 로그인 수단 ID를 반환한다.
     *
     * @return 로그인 수단 ID
     */
    UUID getIdentityId() {
        return identityId;
    }

    /**
     * 인증 목적을 반환한다.
     *
     * @return 인증 목적
     */
    ChallengePurpose getPurpose() {
        return purpose;
    }

    /**
     * 인증 대상을 반환한다.
     *
     * @return 인증 대상
     */
    String getTarget() {
        return target;
    }

    /**
     * 일회성 비밀값의 해시를 반환한다.
     *
     * @return 해시
     */
    byte[] getSecretDigest() {
        return secretDigest;
    }

    /**
     * 틀린 비밀값으로 시도한 횟수를 반환한다.
     *
     * @return 실패 횟수
     */
    int getFailedAttempts() {
        return failedAttempts;
    }

    /**
     * 발급 시각을 반환한다.
     *
     * @return 발급 시각
     */
    Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 만료 시각을 반환한다.
     *
     * @return 만료 시각
     */
    Instant getExpiresAt() {
        return expiresAt;
    }

    /**
     * 사용 완료 시각을 반환한다.
     *
     * @return 사용 완료 시각
     */
    Instant getConsumedAt() {
        return consumedAt;
    }

    /**
     * 무효화 시각을 반환한다.
     *
     * @return 무효화 시각
     */
    Instant getInvalidatedAt() {
        return invalidatedAt;
    }
}
