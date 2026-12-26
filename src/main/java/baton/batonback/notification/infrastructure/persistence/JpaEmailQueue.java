package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.account.api.AccountContact;
import baton.batonback.notification.domain.delivery.EmailTopic;
import baton.batonback.notification.domain.inbox.NotificationKind;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 업무와 서비스 알림을 저장한 트랜잭션에서 이메일 전달 여부만 기록한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaEmailQueue {

    private final EntityManager em;
    private final AccountContact contacts;

    /** 발송 가능 시각이 없거나 생성 당시 수신을 거절한 경우 나중에 설정을 켜도 되살리지 않는다. */
    public void enqueue(UUID notice, UUID recipient, String kind, Instant now, Instant due) {
        var topic = EmailTopic.of(NotificationKind.from(kind));
        if (topic == EmailTopic.IN_APP_ONLY) return;

        boolean send = due != null && switch (topic) {
            case RECOMMENDATION -> contacts.canReceiveRecommendation(recipient);
            case INTERVIEW -> contacts.canReceiveInterviewChange(recipient);
            case REQUIRED -> contacts.canReceiveNotice(recipient);
            case IN_APP_ONLY -> false;
        };
        em.createNativeQuery("""
                insert into notification_delivery
                    (id, notification_id, channel, delivery_state, next_attempt_at, created_at, updated_at)
                values (:id, :notice, 'EMAIL', :state, :due, :now, :now)
                """).setParameter("id", UUID.randomUUID()).setParameter("notice", notice)
                .setParameter("state", send ? "PENDING" : "SKIPPED")
                .setParameter("due", send ? due : null).setParameter("now", now).executeUpdate();
    }
}
