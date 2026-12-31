package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.application.port.AccountStates;
import baton.batonback.account.domain.account.Standing;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 제재 결정, 정지 만료와 토큰 발급이 같은 회원 행에서 순서를 정하도록 한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaAccountStates implements AccountStates {

    private final EntityManager em;

    /** 비밀번호 재설정과 같은 순서로 로그인 수단부터 잠근다. */
    @Override
    public void lockForIssue(UUID id) {
        em.createNativeQuery("select id from auth_identity where account_id=:id for share")
                .setParameter("id", id).getResultList();
        lock(id);
    }

    /** 로그인 과정에서 미리 읽은 회원도 잠금 이후의 상태로 다시 읽는다. */
    @Override
    public Standing lock(UUID id) {
        var row = em.find(AccountJpaEntity.class, id);
        if (row == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        em.refresh(row, LockModeType.PESSIMISTIC_WRITE);
        return new Standing(id, row.getRole(), row.getStatus());
    }

    /** 한 트랜잭션에서 뒤따르는 다른 모듈 조회에도 상태를 반영한다. */
    @Override
    public void save(Standing next, Instant at) {
        em.find(AccountJpaEntity.class, next.id()).updateStatus(next.status(), at);
        em.flush();
    }

    /** 운영 전환 시 오래된 탈퇴 건도 작은 단위로 처리한다. */
    @Override
    public List<UUID> pendingErasure() {
        List<?> rows = em.createNativeQuery("""
                select id from account where status='WITHDRAWN' and erased_at is null
                order by withdrawn_at, id limit 10 for update skip locked
                """, UUID.class).getResultList();
        return rows.stream().map(UUID.class::cast).toList();
    }

    /** 잠금 때문에 건너뛴 회원이 있으면 전체 정리를 마쳤다고 보고하지 않는다. */
    @Override
    public boolean hasPendingErasure() {
        return (Boolean) em.createNativeQuery("""
                select exists(select 1 from account where status='WITHDRAWN' and erased_at is null)
                """, Boolean.class).getSingleResult();
    }

    /** 이전 인증 주소까지 계정과 로그인 수단 양쪽으로 찾아 외래 키의 역순으로 삭제한다. */
    @Override
    public void erase(UUID member, Instant at) {
        var row = em.find(AccountJpaEntity.class, member);
        row.erase(at);
        em.flush();
        em.createNativeQuery("""
                delete from auth_challenge where account_id=:id or identity_id in
                (select id from auth_identity where account_id=:id)
                """).setParameter("id", member).executeUpdate();
        em.createNativeQuery("delete from auth_identity where account_id=:id")
                .setParameter("id", member).executeUpdate();
        em.createNativeQuery("delete from terms_acceptance where account_id=:id")
                .setParameter("id", member).executeUpdate();
    }
}
