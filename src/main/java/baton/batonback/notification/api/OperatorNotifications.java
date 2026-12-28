package baton.batonback.notification.api;

import java.time.Instant;
import java.util.UUID;

/** 운영 안내의 내용 없이 서비스 안에서 확인할 대상만 받는다. */
public interface OperatorNotifications {

    /** 공고 또는 매칭 한 곳에만 연결하고 외부 발송 대기를 만들지 않는다. */
    void send(UUID recipient, UUID eventId, UUID jobRequestId, UUID caseId, Instant occurredAt);
}
