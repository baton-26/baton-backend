package baton.batonback.matching.infrastructure.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 원장이 제시한 후보 하나다. 새 일정 회차가 시작되어도 이전 후보는 보존한다. */
@Entity
@Table(name = "interview_slot")
class InterviewSlotJpaEntity {

    @Id UUID id;
    UUID caseId;
    int scheduleVersion;
    Instant startAt;
    Instant endAt;
    UUID proposedBy;
    Instant createdAt;

    /** 면접 저장소와 JPA가 생성한다. */
    protected InterviewSlotJpaEntity() {}
}
