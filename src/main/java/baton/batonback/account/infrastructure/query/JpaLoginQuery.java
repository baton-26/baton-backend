package baton.batonback.account.infrastructure.query;

import baton.batonback.account.application.port.LoginQuery;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 보호 요청마다 최신 회원 상태와 로그인 수단을 함께 확인한다. */
@Repository
@RequiredArgsConstructor
class JpaLoginQuery implements LoginQuery {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public State find(UUID id) {
        Object[] row = em.createQuery("""
                select a.role, a.status, i.credentialVersion, i.verifiedAt
                from AccountJpaEntity a join AuthIdentityJpaEntity i on i.accountId = a.id
                where a.id = :id
                """, Object[].class).setParameter("id", id).getSingleResultOrNull();
        return row == null ? null : new State(row[0].toString(), row[1].toString(), (int) row[2], row[3] != null);
    }
}
