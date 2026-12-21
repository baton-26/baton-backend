package baton.batonback.matching.infrastructure.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 매칭 하나에 면접 한 건을 두고 다시 성사되면 일정 회차만 올린다. */
@Entity
@Table(name = "interview")
class InterviewJpaEntity {

    @Id UUID caseId;
    String state;
    int scheduleVersion;
    String venue;
    UUID selectedSlotId;
    Instant instructorConfirmedAt;
    Instant ownerConfirmedAt;
    Instant firstConfirmedAt;

    /** 매칭 저장소와 JPA가 생성한다. */
    protected InterviewJpaEntity() {}
}
