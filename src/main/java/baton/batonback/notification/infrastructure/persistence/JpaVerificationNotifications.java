package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.api.VerificationNotifications;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 검수 결과가 확정되는 트랜잭션에서 알림과 채널별 전달 상태를 함께 기록한다. */
@Repository
@RequiredArgsConstructor
class JpaVerificationNotifications implements VerificationNotifications {

    private final EntityManager em;
    private final JpaEmailQueue emails;
    private final Clock clock;

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void decided(UUID recipient, UUID verificationId) {
        var id = UUID.randomUUID();
        var now = clock.instant();
        int inserted = em.createNativeQuery("""
                insert into notification (id, recipient_id, event_key, kind, verification_id, created_at)
                values (:id, :recipient, :key, 'VERIFICATION_RESULT', :event, :now)
                on conflict (event_key, recipient_id) do nothing
                """).setParameter("id", id).setParameter("recipient", recipient)
                .setParameter("key", "VERIFICATION_RESULT:" + verificationId)
                .setParameter("event", verificationId).setParameter("now", now).executeUpdate();
        if (inserted == 1) emails.enqueue(id, recipient, "VERIFICATION_RESULT", now, now);
    }
}
