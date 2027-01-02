package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.domain.delivery.EmailDelivery;
import baton.batonback.notification.domain.inbox.NotificationKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 사건 키는 발송 자격 검사와 정리 실패 작업 구분에만 사용하고 응답에는 넣지 않는다. */
@Entity
@Table(name = "notification")
class NotificationJpaEntity {

    @Id
    private UUID id;

    @Column(name = "recipient_id", nullable = false)
    private UUID recipientId;

    @Column(nullable = false)
    private String kind;

    @Column(name = "event_key", nullable = false)
    private String eventKey;

    @Column(name = "case_id")
    private UUID caseId;

    @Column(name = "job_request_id")
    private UUID jobRequestId;

    @Column(name = "verification_id")
    private UUID verificationId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    /** JPA에서 사용하는 생성자다. */
    protected NotificationJpaEntity() {
    }

    /** 알림의 원래 수신자와 사건을 잠근 발송 기록에 결합한다. */
    EmailDelivery delivery(EmailDeliveryJpaEntity row) {
        return new EmailDelivery(row.id, recipientId, NotificationKind.from(kind), caseId,
                eventKey, row.createdAt, row.attemptCount, row.nextAttemptAt, row.leaseUntil,
                row.deliveryState, EmailDelivery.Failure.from(row.lastErrorCode),
                row.sentAt != null || row.providerMessageId != null);
    }
}
