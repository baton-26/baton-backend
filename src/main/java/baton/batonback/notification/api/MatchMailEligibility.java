package baton.batonback.notification.api;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 매칭 모듈이 요청의 유효성과 발송 가능 시각만 알려 준다. 응답과 장소는 공유하지 않는다. */
public interface MatchMailEligibility {

    /** 이미 끝난 요청은 빈 값, 야간 추천은 응답 기한 전에 보낼 수 있는 다음 시각을 반환한다. */
    Optional<Instant> eligibleAt(UUID matchId, UUID recipient, String kind, String eventKey, Instant at);
}
