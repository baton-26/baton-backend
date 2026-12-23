package baton.batonback.safety.infrastructure.persistence;

import baton.batonback.safety.domain.Sanction;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 제재 사유와 사후 해제 기록을 서로 다른 칸에 보관한다. */
@Entity
@Table(name = "account_sanction")
class SanctionJpaEntity {

    @Id UUID id;
    UUID accountId;
    UUID reportId;
    UUID decidedBy;
    @Enumerated(EnumType.STRING) Sanction.Kind kind;
    String reason;
    Instant startsAt;
    Instant endsAt;
    Instant revokedAt;
    UUID revokedBy;
    String revokeReason;
}
