package baton.batonback.notification.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 알림함 전용 매핑이다. 알림 생성에 쓰는 사건 키와 외부 발송 정보는 읽지 않는다. */
@Entity
@Table(name = "notification")
class NotificationJpaEntity {

    @Id
    private UUID id;

    @Column(name = "recipient_id", nullable = false)
    private UUID recipientId;

    @Column(nullable = false)
    private String kind;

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
}
