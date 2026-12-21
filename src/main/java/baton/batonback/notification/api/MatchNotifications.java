package baton.batonback.notification.api;

import java.time.Instant;
import java.util.UUID;

/** 매칭 상태를 바꾸는 트랜잭션 안에서 양측의 추천 알림을 기록한다. */
public interface MatchNotifications {

    /** 이메일 발송 대기 시각이 없으면 서비스 안에서만 표시한다. */
    void recommended(UUID match, UUID round, UUID owner, UUID instructor, Instant now, Instant emailAt);

    /** 본인이 이미 응답한 회차의 미발송 안내만 취소한다. */
    void answered(UUID round, UUID recipient, Instant now);

    /** 양쪽이 함께 결정한 면접 조율 시작을 알린다. */
    void matched(UUID match, UUID round, UUID owner, UUID instructor, Instant now);

    /** 일정 조율 중인 면접이 취소된 사실만 상대에게 알린다. */
    void cancelled(UUID match, UUID recipient, UUID round, Instant now);

    /** 학원 제외 등 내부 사유는 전달하지 않고 발송 전인 추천 이메일도 중지한다. */
    void ended(UUID match, UUID recipient, UUID round, Instant now);
}
