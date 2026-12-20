package baton.batonback.notification.api;

import java.time.Instant;
import java.util.UUID;

/** 구인 공고에 연결된 서비스 내 알림을 저장한다. */
public interface JobNotifications {

    /** 같은 공고가 여러 번 마감될 수 있으므로 자동 중지 사건마다 한 번씩 알린다. */
    void autoPaused(UUID recipient, UUID jobId, UUID eventId, Instant occurredAt);
}
