package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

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
}
