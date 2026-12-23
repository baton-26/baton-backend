package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.MatchCase;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 매칭 상태를 저장한다. 다른 모듈의 계정과 공고에는 ID로만 연결한다. */
@Entity
@Table(name = "match_case")
public class MatchCaseJpaEntity {

    @Id UUID id;
    UUID jobRequestId;
    UUID ownerId;
    UUID instructorId;
    int matchNo;
    @Enumerated(EnumType.STRING)
    MatchCase.State state;
    String source;
    UUID createdBy;
    String closeReason;
    Instant closedAt;
    Instant createdAt;
    Instant updatedAt;
    String hiringOutcome;
    UUID resultReportedBy;
    Instant resultReportedAt;
    Instant hiringConfirmDueAt;
    Instant hiringDisputedAt;
    Instant hiringDisputeReviewedAt;
    Instant hiringConfirmedAt;

    /** 새 매칭은 번호 충돌을 처리하는 저장소가 생성한다. */
    protected MatchCaseJpaEntity() {}
}
