package baton.batonback.audit.infrastructure.persistence;

import baton.batonback.audit.api.AuditTrail;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 수정과 삭제 기능을 노출하지 않는 단순 저장 어댑터다. */
@Repository
@RequiredArgsConstructor
class JpaAuditTrail implements AuditTrail {

    private final EntityManager em;
    private final Clock clock;

    /** 감사 저장 실패 시 업무 결과와 열람 응답을 함께 중단한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Event event) {
        em.createNativeQuery("""
                insert into audit_event (id, actor_id, target_type, target_id, action, purpose, result, occurred_at)
                values (:id, :actor, :type, :target, :action, :purpose, :result, :now)
                """).setParameter("id", UUID.randomUUID())
                .setParameter("actor", event.actorId())
                .setParameter("type", event.target().name())
                .setParameter("target", event.targetId())
                .setParameter("action", event.action().name())
                .setParameter("purpose", event.purpose().name())
                .setParameter("result", event.result().name())
                .setParameter("now", clock.instant()).executeUpdate();
    }
}
