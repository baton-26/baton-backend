package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.domain.delivery.EmailDeliveries;
import baton.batonback.notification.domain.delivery.EmailDelivery;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 잠금은 발송 준비와 결과 저장 동안에만 유지한다. SMTP 연결 도중에는 DB 연결이 필요 없다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaEmailDeliveries implements EmailDeliveries {

    private final EntityManager em;

    /** 처리 기한이 지난 작업도 함께 회수한다. 활성 작업과 미래 예약은 건드리지 않는다. */
    @Override
    @Transactional(readOnly = true)
    public List<UUID> due(Instant now, int limit) {
        List<?> ids = em.createNativeQuery("""
                select id from notification_delivery
                where channel='EMAIL' and delivery_state='PENDING'
                  and sent_at is null and provider_message_id is null
                  and ((lease_until is null and next_attempt_at<=:now) or lease_until<=:now)
                order by coalesce(lease_until, next_attempt_at), id
                """, UUID.class).setParameter("now", now).setMaxResults(limit).getResultList();
        return ids.stream().map(UUID.class::cast).toList();
    }

    /** 상태가 바뀐 행도 현재 상태를 돌려줘 재예약과 중복 요청을 구분한다. */
    @Override
    public Optional<EmailDelivery> lock(UUID id) {
        var row = (EmailDeliveryJpaEntity) em.createNativeQuery("""
                select * from notification_delivery where id=:id and channel='EMAIL'
                for update
                """, EmailDeliveryJpaEntity.class).setParameter("id", id).getSingleResultOrNull();
        if (row == null) return Optional.empty();
        var notice = em.find(NotificationJpaEntity.class, row.notificationId);
        return Optional.of(notice.delivery(row));
    }

    /** 직전에 잠가서 영속성 컨텍스트에 있는 행에 도메인의 결정을 반영한다. */
    @Override
    public void save(UUID id, EmailDelivery.Change change, Instant now) {
        var row = em.find(EmailDeliveryJpaEntity.class, id);
        row.apply(change, now);
    }
}
