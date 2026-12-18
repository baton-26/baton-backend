package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.challenge.AuthChallenge;

/**
 * 일회성 인증 요청의 도메인 객체와 JPA 엔티티를 서로 옮겨 담는다.
 */
final class AuthChallengeMapper {

    /** 인스턴스를 만들지 않는 도구 클래스다. */
    private AuthChallengeMapper() {
    }

    /**
     * 인증 요청을 {@code auth_challenge} 테이블의 줄로 옮긴다.
     *
     * @param challenge 인증 요청
     * @return 저장할 엔티티
     */
    static AuthChallengeJpaEntity toEntity(AuthChallenge challenge) {
        return new AuthChallengeJpaEntity(challenge.id(), challenge.accountId(), challenge.identityId(),
                challenge.purpose(), challenge.target(), challenge.secretDigest(), challenge.failedAttempts(),
                challenge.createdAt(), challenge.expiresAt(), challenge.consumedAt(), challenge.invalidatedAt());
    }

    /**
     * DB에서 읽은 줄을 인증 요청으로 옮긴다.
     *
     * @param entity 조회한 엔티티
     * @return 저장된 상태 그대로의 인증 요청
     */
    static AuthChallenge toDomain(AuthChallengeJpaEntity entity) {
        return AuthChallenge.restore(entity.getId(), entity.getAccountId(), entity.getIdentityId(),
                entity.getPurpose(), entity.getTarget(), entity.getSecretDigest(), entity.getFailedAttempts(),
                entity.getCreatedAt(), entity.getExpiresAt(), entity.getConsumedAt(), entity.getInvalidatedAt());
    }
}
