package baton.batonback.notification.domain.delivery;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 발송 대기를 선별한 뒤 건별로 처리권과 완료 상태를 기록한다. */
public interface EmailDeliveries {

    /** 예약 시각과 ID 순으로 이번에 처리할 이메일 ID만 읽는다. */
    List<UUID> due(Instant now, int limit);

    /** 아직 처리할 수 있는 건을 잠그고 최신 상태를 읽는다. */
    Optional<EmailDelivery> lock(UUID id);

    /** 현재 트랜잭션에서 잠근 발송 건에만 변경을 반영한다. */
    void save(UUID id, EmailDelivery.Change change, Instant now);
}
