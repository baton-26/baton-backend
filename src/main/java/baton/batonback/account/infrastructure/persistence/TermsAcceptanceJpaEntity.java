package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.terms.TermsType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code terms_acceptance} 테이블의 한 줄, 곧 약관 동의 기록 한 건이다.
 *
 * <p>회원은 연관 관계가 아니라 ID 값으로만 가리킨다.
 */
@Entity
@Table(name = "terms_acceptance")
public class TermsAcceptanceJpaEntity {

    /** 약관 동의 ID */
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** 동의한 회원 ID */
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    /** 약관 종류 */
    @Enumerated(EnumType.STRING)
    @Column(name = "terms_type", nullable = false, updatable = false)
    private TermsType termsType;

    /** 동의한 약관의 버전 */
    @Column(name = "terms_version", nullable = false, updatable = false)
    private String termsVersion;

    /** 동의 시각 */
    @Column(name = "agreed_at", nullable = false, updatable = false)
    private Instant agreedAt;

    /** 철회 시각. 철회하지 않았으면 비어 있다. */
    @Column(name = "withdrawn_at")
    private Instant withdrawnAt;

    /** JPA가 조회 결과를 담을 때 쓰는 생성자다. 코드에서 직접 부르지 않는다. */
    protected TermsAcceptanceJpaEntity() {
    }

    /**
     * 새 약관 동의를 저장할 줄을 만든다. 철회 시각은 비워 둔다.
     *
     * @param id 약관 동의 ID
     * @param accountId 동의한 회원 ID
     * @param termsType 약관 종류
     * @param termsVersion 동의한 약관의 버전
     * @param agreedAt 동의 시각
     */
    TermsAcceptanceJpaEntity(UUID id, UUID accountId, TermsType termsType, String termsVersion, Instant agreedAt) {
        this.id = id;
        this.accountId = accountId;
        this.termsType = termsType;
        this.termsVersion = termsVersion;
        this.agreedAt = agreedAt;
    }
}
