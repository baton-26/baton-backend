package baton.batonback.safety.infrastructure.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 차단 시작부터 해제까지 보존하는 단방향 기록이다. */
@Entity
@Table(name = "account_block")
class BlockJpaEntity {
    @Id UUID id;
    UUID blockerId;
    UUID blockedId;
    Instant startedAt;
    Instant endedAt;
}
