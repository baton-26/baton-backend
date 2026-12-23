package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.application.port.AccountStates;
import baton.batonback.account.domain.account.Standing;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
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
}
