package baton.batonback.account.infrastructure.query;

import baton.batonback.account.api.AccountContact;
import baton.batonback.account.domain.account.AccountStatus;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 계정·인증 안내는 선택 알림 설정과 무관하게 받을 수 있다. */
@Repository
@RequiredArgsConstructor
class JpaAccountContact implements AccountContact {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public boolean canReceiveRecommendation(UUID id) {
        return em.createQuery("""
                select count(a) from AccountJpaEntity a where a.id = :id and a.status = ACTIVE
                and a.notifyNewMatch = true and a.notifyEmail = true
                and a.email is not null and a.emailVerifiedAt is not null
                """, Long.class).setParameter("id", id).getSingleResult() == 1;
    }

    /** {@inheritDoc} */
    @Override
    public boolean canReceiveNotice(UUID id) {
        return em.createQuery("""
                select count(a) from AccountJpaEntity a where a.id = :id and a.status = :status
                and a.email is not null and a.emailVerifiedAt is not null
                """, Long.class).setParameter("id", id).setParameter("status", AccountStatus.ACTIVE)
                .getSingleResult() > 0;
    }
}
