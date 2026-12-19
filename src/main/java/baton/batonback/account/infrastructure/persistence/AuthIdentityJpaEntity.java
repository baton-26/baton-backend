package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.account.AuthProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code auth_identity} 테이블의 한 줄, 곧 회원의 로그인 수단 한 건이다.
 *
 * <p>회원은 연관 관계가 아니라 ID 값으로만 가리킨다.
 */
@Entity
@Table(name = "auth_identity")
@Getter(AccessLevel.PACKAGE)
public class AuthIdentityJpaEntity {

    /** 로그인 수단 ID */
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** 이 로그인 수단을 가진 회원 ID */
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    /** 로그인 공급자 */
    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, updatable = false)
    private AuthProvider provider;

    /** 공급자 안에서 회원을 가리키는 값. 이메일 로그인은 로그인 이메일이다. */
    @Column(name = "provider_subject", nullable = false)
    private String providerSubject;

    /** 비밀번호 해시. 소셜 로그인은 비어 있다. 원문은 저장하지 않는다. */
    @Column(name = "password_hash")
    private String passwordHash;

    /** 자격 증명 버전. 비밀번호를 바꿀 때만 올린다. */
    @Column(name = "credential_version", nullable = false)
    private int credentialVersion;

    /** 인증 완료 시각. 아직 인증하지 않았으면 비어 있다. */
    @Column(name = "verified_at")
    private Instant verifiedAt;

    /** 등록 시각 */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** 도메인이 함께 바꾼 해시와 버전을 한 행에 반영한다. */
    void updatePassword(String hash, int version) {
        passwordHash = hash;
        credentialVersion = version;
    }

    /** JPA가 조회 결과를 담을 때 쓰는 생성자다. 코드에서 직접 부르지 않는다. */
    protected AuthIdentityJpaEntity() {
    }

    /** 로그인 수단의 인증 완료 시각을 반영한다. */
    void updateVerifiedAt(Instant verifiedAt) {
        this.verifiedAt = verifiedAt;
    }

    /**
     * 새 로그인 수단을 저장할 줄을 만든다.
     *
     * @param id 로그인 수단 ID
     * @param accountId 회원 ID
     * @param provider 로그인 공급자
     * @param providerSubject 공급자 안에서 회원을 가리키는 값
     * @param passwordHash 비밀번호 해시. 소셜 로그인은 {@code null}
     * @param credentialVersion 자격 증명 버전
     * @param verifiedAt 인증 완료 시각
     * @param createdAt 등록 시각
     */
    AuthIdentityJpaEntity(UUID id, UUID accountId, AuthProvider provider, String providerSubject,
            String passwordHash, int credentialVersion, Instant verifiedAt, Instant createdAt) {
        this.id = id;
        this.accountId = accountId;
        this.provider = provider;
        this.providerSubject = providerSubject;
        this.passwordHash = passwordHash;
        this.credentialVersion = credentialVersion;
        this.verifiedAt = verifiedAt;
        this.createdAt = createdAt;
    }
}
