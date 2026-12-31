package baton.batonback.notification.api;

import java.time.Instant;
import java.util.UUID;

/** 운영자가 보내는 안내와 운영자가 받는 내부 장애 알림을 다룬다. */
public interface OperatorNotifications {

    /** 공고 또는 매칭 한 곳에만 연결하고 외부 발송 대기를 만들지 않는다. */
    void send(UUID recipient, UUID eventId, UUID jobRequestId, UUID caseId, Instant occurredAt);

    /** 개인정보 정리 실패를 활성 운영자 알림함에 남기고 실제 수신자 수를 반환한다. */
    int privacyCleanupFailed(Instant occurredAt);
}
