package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.Attendance;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
    @Enumerated(EnumType.STRING)
    Attendance.Status heldStatus;
    @Enumerated(EnumType.STRING)
    Attendance.Reason notHeldReason;
    UUID heldRecordedBy;
    Instant heldRecordedAt;

    /** 이전 회차의 실제 기록은 이력에 보존하고 새 면접에서 재사용하지 않는다. */
    void clearAttendance() {
        heldStatus = null;
        notHeldReason = null;
        heldRecordedBy = null;
        heldRecordedAt = null;
    }

    /** 매칭 저장소와 JPA가 생성한다. */
    protected InterviewJpaEntity() {}
}
