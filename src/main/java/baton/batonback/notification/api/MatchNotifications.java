package baton.batonback.notification.api;

import java.time.Instant;
import java.util.UUID;

/** 매칭 상태를 바꾸는 트랜잭션 안에서 양측의 추천 알림을 기록한다. */
public interface MatchNotifications {

    /** 이메일 발송 대기 시각이 없으면 서비스 안에서만 표시한다. */
    void recommended(UUID match, UUID round, UUID owner, UUID instructor, Instant now, Instant emailAt);

    /** 학원 제외 등 내부 사유는 전달하지 않고 발송 전인 추천 이메일도 중지한다. */
    void ended(UUID match, UUID owner, UUID round, Instant now);
}
