package baton.batonback.account.infrastructure.query;

import baton.batonback.account.api.InstructorAccounts;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.AccountStatus;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 계정 원문을 노출하지 않고 활성 강사 여부만 확인한다. */
@Repository
@RequiredArgsConstructor
class JpaInstructorAccounts implements InstructorAccounts {

    private final EntityManager em;

    /** 프로필이 아직 없어도 그 사이 탈퇴가 확정될 수 없게 회원부터 잠근다. */
    @Override
    public boolean lockActive(UUID id) {
        return em.createNativeQuery("""
                select id from account where id=:id and role='INSTRUCTOR' and status='ACTIVE' for share
                """, UUID.class).setParameter("id", id).getSingleResultOrNull() != null;
    }

    /** {@inheritDoc} */
    @Override
    public boolean active(UUID id) {
        return em.createQuery("""
                select count(a) from AccountJpaEntity a where a.id = :id and a.status = :active and a.role = :role
                """, Long.class).setParameter("id", id).setParameter("active", AccountStatus.ACTIVE)
                .setParameter("role", AccountRole.INSTRUCTOR).getSingleResult() == 1;
    }
}
