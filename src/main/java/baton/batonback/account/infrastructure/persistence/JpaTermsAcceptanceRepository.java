package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.terms.TermsAcceptance;
import baton.batonback.account.domain.terms.TermsAcceptanceRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 약관 동의 기록을 JPA로 저장한다. 쌓기만 하는 기록이라 도메인 값을 엔티티로 바로 옮겨 저장한다.
 */
@Repository
class JpaTermsAcceptanceRepository implements TermsAcceptanceRepository {

    private final EntityManager entityManager;

    /**
     * @param entityManager JPA 저장 창구
     */
    JpaTermsAcceptanceRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** {@inheritDoc} */
    @Override
    public void addAll(List<TermsAcceptance> acceptances) {
        for (TermsAcceptance acceptance : acceptances) {
            entityManager.persist(new TermsAcceptanceJpaEntity(acceptance.id(), acceptance.accountId(),
                    acceptance.type(), acceptance.version(), acceptance.agreedAt()));
        }
    }
}
