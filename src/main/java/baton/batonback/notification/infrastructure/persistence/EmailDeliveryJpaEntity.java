package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.domain.delivery.EmailDelivery;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 발송 작업이 사용하는 notification_delivery의 컬럼을 매핑한다. */
@Entity
@Table(name = "notification_delivery")
class EmailDeliveryJpaEntity {

    @Id UUID id;
    UUID notificationId;
    String channel;
    @Enumerated(EnumType.STRING) EmailDelivery.State deliveryState;
    int attemptCount;
    Instant nextAttemptAt;
    Instant leaseUntil;
    String lastErrorCode;
    String providerMessageId;
    Instant sentAt;
    Instant createdAt;
    Instant updatedAt;

    /** JPA에서 기존 발송 기록을 읽을 때 사용한다. */
    protected EmailDeliveryJpaEntity() {}

    /** 하나의 도메인 결정으로 예약과 처리 기한을 동시에 교체한다. */
    void apply(EmailDelivery.Change change, Instant now) {
        deliveryState = change.state();
        attemptCount = change.attempts();
        nextAttemptAt = change.nextAttemptAt();
        leaseUntil = change.leaseUntil();
        lastErrorCode = change.error();
        sentAt = change.sentAt();
        updatedAt = now;
    }
}
