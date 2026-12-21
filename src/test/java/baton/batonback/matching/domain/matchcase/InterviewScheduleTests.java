package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 고정 시각으로 후보 제시와 선택 기한의 경계를 검증한다. */
class InterviewScheduleTests {

    private static final Instant START = Instant.parse("2027-01-11T00:00:00Z");
    private static final List<Time> TIMES = List.of(new Time(START, START.plusSeconds(1800)),
            new Time(START.plusSeconds(1800), START.plusSeconds(3600)),
            new Time(START.plusSeconds(3600), START.plusSeconds(5400)));
    private final InterviewSchedule empty = new InterviewSchedule("SCHEDULING", 1, null, List.of());

    /** 선택 기한은 종료 시각이 아니라 시작 시각이다. */
    @Test
    void expiresExactlyAtStartOfEachSlot() {
        assertThat(empty.expired(START)).isFalse();
        var schedule = empty.propose(1, TIMES.reversed(), "  ", START.minusNanos(1));
        assertThat(schedule.venue()).isNull();
        assertThat(schedule.slots().getFirst().upcoming(START.minusNanos(1))).isTrue();
        assertThat(schedule.slots().getFirst().upcoming(START)).isFalse();
        assertThat(schedule.slots().get(1).upcoming(START)).isTrue();
        var last = TIMES.getLast().startAt();
        assertThat(schedule.expired(last.minusNanos(1))).isFalse();
        assertThat(schedule.needsProposal(last.minusNanos(1))).isFalse();
        assertThat(schedule.expired(last)).isTrue();
        assertThat(schedule.needsProposal(last)).isTrue();
        var confirmed = new InterviewSchedule("CONFIRMED", 1, null, schedule.slots());
        assertThat(confirmed.needsProposal(last)).isFalse();
        assertThat(confirmed.expired(last)).isFalse();
    }

    /** 시작 시각에 도달한 후보는 최초 제출할 때도 거절한다. */
    @Test
    void rejectsAlreadyStartingAndMisalignedIntervals() {
        assertThatThrownBy(() -> empty.propose(1, TIMES, null, START))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(CommonErrorCode.REQUEST_INVALID));
        assertThatThrownBy(() -> new Time(START, START.plusSeconds(1799))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new Time(START, START.plusSeconds(1800).plusNanos(1)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new Time(START, START)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new Time(START, null)).isInstanceOf(BusinessException.class);
    }
}
