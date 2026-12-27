package baton.batonback.notification.domain.delivery;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 발송 대기를 선별한 뒤 건별로 처리권과 완료 상태를 기록한다. */
public interface EmailDeliveries {

    /** 발송 예약 시각이나 작업 기한이 지난 이메일 ID만 읽는다. */
    List<UUID> due(Instant now, int limit);

    /** 자동 발송과 운영자 재예약 모두 같은 이메일 행을 잠근 뒤 최신 상태를 판단한다. */
    Optional<EmailDelivery> lock(UUID id);

    /** 현재 트랜잭션에서 잠근 발송 건에만 변경을 반영한다. */
    void save(UUID id, EmailDelivery.Change change, Instant now);
}
