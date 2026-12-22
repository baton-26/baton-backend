package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 예정 종료 시각의 양쪽 경계를 실제 시계에 의존하지 않고 검사한다. */
class AttendanceBoundaryTests {

    /** 마지막 1나노초 동안은 아직 면접을 진행 중인 것으로 본다. */
    @Test
    void acceptsFromEndTime() {
        var end = Instant.parse("2026-12-22T06:00:00Z");
        var slot = new InterviewSchedule.Slot(UUID.randomUUID(), new InterviewSchedule.Time(end.minusSeconds(1800), end));
        var confirmed = end.minusSeconds(7200);
        var schedule = new InterviewSchedule("CONFIRMED", 1, null, List.of(slot), slot.id(), confirmed, confirmed, confirmed);
        var record = new Attendance(1, slot.id(), Attendance.Status.HELD, null, null);
        assertThatThrownBy(() -> schedule.recordAttendance(record, end.minusNanos(1))).isInstanceOf(BusinessException.class);
        assertThat(schedule.recordAttendance(record, end).held()).isTrue();
    }
}
