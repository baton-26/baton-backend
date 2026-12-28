package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.api.OperatorNotifications;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 운영 이력과 각 수신자의 알림이 함께 저장되거나 모두 취소되도록 한다. */
@Repository
@RequiredArgsConstructor
class JpaOperatorNotifications implements OperatorNotifications {

    private final EntityManager em;

    /** 외부 발송 대기와 본문 사본 없이 동일 사건의 알림을 한 번만 저장한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(UUID recipient, UUID eventId, UUID jobRequestId, UUID caseId, Instant occurredAt) {
        if ((jobRequestId == null) == (caseId == null)) throw new IllegalArgumentException("운영 안내 대상 오류");
        em.createNativeQuery("""
                insert into notification(id, recipient_id, event_key, kind, job_request_id, case_id, created_at)
                values (:id, :recipient, :key, 'OPERATOR_NOTICE', :job, :caseId, :now)
                """).setParameter("id", UUID.randomUUID()).setParameter("recipient", recipient)
                .setParameter("key", "OPERATOR_NOTICE:" + eventId).setParameter("job", jobRequestId)
                .setParameter("caseId", caseId).setParameter("now", occurredAt).executeUpdate();
    }
}
