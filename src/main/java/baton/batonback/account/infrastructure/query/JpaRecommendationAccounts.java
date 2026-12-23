package baton.batonback.account.infrastructure.query;

import baton.batonback.account.api.RecommendationAccounts;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 정지·탈퇴와 역할 불일치는 후보 대조 전에 걸러낸다. */
@Repository
@RequiredArgsConstructor
class JpaRecommendationAccounts implements RecommendationAccounts {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public boolean activeOwner(UUID owner) {
        return activeOwners(Set.of(owner)).contains(owner);
    }

    /** {@inheritDoc} */
    @Override
    public Set<UUID> activeOwners(Collection<UUID> owners) {
        if (owners.isEmpty()) return Set.of();
        return Set.copyOf(em.createQuery("""
                select a.id from AccountJpaEntity a where a.id in :ids and a.role = OWNER and a.status = ACTIVE
                """, UUID.class).setParameter("ids", owners).getResultList());
    }

    /** {@inheritDoc} */
    @Override
    public Set<UUID> activeInstructors(Collection<UUID> instructors) {
        if (instructors.isEmpty()) return Set.of();
        return Set.copyOf(em.createQuery("""
                select a.id from AccountJpaEntity a where a.id in :ids and a.role = INSTRUCTOR and a.status = ACTIVE
                """, UUID.class).setParameter("ids", instructors).getResultList());
    }
}
