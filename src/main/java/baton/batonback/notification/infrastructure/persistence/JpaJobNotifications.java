package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.api.JobNotifications;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 자동 중지와 같은 트랜잭션에 알림을 저장한다. 외부 발송 정책을 정하기 전에는 앱 안에서만 알린다. */
@Repository
@RequiredArgsConstructor
class JpaJobNotifications implements JobNotifications {

    private final EntityManager em;

    /** 동일 이력의 재처리만 무시한다. 연장하고 재개한 뒤의 마감은 새 이력이다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void autoPaused(UUID recipient, UUID jobId, UUID eventId, Instant occurredAt) {
        em.createNativeQuery("""
                insert into notification (id, recipient_id, event_key, kind, job_request_id, created_at)
                values (:id, :recipient, :key, 'JOB_AUTO_PAUSED', :job, :occurred)
                on conflict (event_key, recipient_id) do nothing
                """).setParameter("id", UUID.randomUUID()).setParameter("recipient", recipient)
                .setParameter("key", "JOB_AUTO_PAUSED:" + eventId).setParameter("job", jobId)
                .setParameter("occurred", occurredAt).executeUpdate();
    }
}
