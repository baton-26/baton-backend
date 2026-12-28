package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.account.domain.challenge.ChallengePurpose;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 일회성 인증 요청을 JPA로 저장하고 찾는다.
 */
@Repository
class JpaAuthChallengeRepository implements AuthChallengeRepository {

    private final EntityManager entityManager;

    /**
     * @param entityManager JPA 저장·조회 창구
     */
    JpaAuthChallengeRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** {@inheritDoc} */
    @Override
    public void add(AuthChallenge challenge) {
        entityManager.persist(AuthChallengeMapper.toEntity(challenge));
    }

    /** {@inheritDoc} */
    @Override
    public Optional<AuthChallenge> findById(UUID id) {
        return Optional.ofNullable(entityManager.find(AuthChallengeJpaEntity.class, id))
                .map(AuthChallengeMapper::toDomain);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<AuthChallenge> lockById(UUID id) {
        return Optional.ofNullable(entityManager.find(AuthChallengeJpaEntity.class, id, LockModeType.PESSIMISTIC_WRITE))
                .map(AuthChallengeMapper::toDomain);
    }

    /** {@inheritDoc} */
    @Override
    public void invalidateNotificationEmails(UUID identityId, Instant now) {
        entityManager.createQuery("""
                update AuthChallengeJpaEntity c set c.invalidatedAt = :now
                where c.identityId = :identityId and c.purpose = :purpose
                  and c.consumedAt is null and c.invalidatedAt is null
                """)
                .setParameter("now", now)
                .setParameter("identityId", identityId)
                .setParameter("purpose", ChallengePurpose.NOTIFICATION_EMAIL_VERIFY)
                .executeUpdate();
    }

    /** {@inheritDoc} */
    @Override
    public void saveConsumption(AuthChallenge consumed) {
        entityManager.find(AuthChallengeJpaEntity.class, consumed.id()).updateConsumedAt(consumed.consumedAt());
        // 이미 사용하거나 무효화된 기록의 시각과 비밀번호 재설정 요청 등은 보존한다.
        entityManager.createQuery("""
                update AuthChallengeJpaEntity c set c.invalidatedAt = :now
                where c.identityId = :identityId and c.purpose = :purpose and c.id <> :consumedId
                  and c.consumedAt is null and c.invalidatedAt is null
                """)
                .setParameter("now", consumed.consumedAt())
                .setParameter("identityId", consumed.identityId())
                .setParameter("purpose", consumed.purpose())
                .setParameter("consumedId", consumed.id())
                .executeUpdate();
    }
}
