package baton.batonback.safety.infrastructure.persistence;

import baton.batonback.account.api.MemberErasure;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 탈퇴한 계정의 차단 관계만 지우고 신고와 미결 사건의 증거는 건드리지 않는다. */
@Repository
@RequiredArgsConstructor
class BlockErasure {

    private final EntityManager em;

    /** 원래 탈퇴 트랜잭션 안에서만 실행해 중간 상태를 남기지 않는다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(MemberErasure event) {
        em.createNativeQuery("delete from account_block where blocker_id=:id or blocked_id=:id")
                .setParameter("id", event.member()).executeUpdate();
    }
}
