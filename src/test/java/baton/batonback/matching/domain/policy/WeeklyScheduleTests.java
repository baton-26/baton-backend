package baton.batonback.matching.domain.policy;

import baton.batonback.matching.domain.policy.WeeklySchedule.Coverage;
import baton.batonback.matching.domain.policy.WeeklySchedule.Slot;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 요일을 넘기거나 시간표가 여러 줄인 경우에도 실제로 겹치는 분을 기준으로 판정한다. */
class WeeklyScheduleTests {

    /** 공고와 강사가 구간을 나눈 위치와 입력 순서에 관계없이 전체 시간을 덮으면 된다. */
    @Test
    void adjacentSlotsCoverSplitShiftsAndMultipleDays() {
        var job = new WeeklySchedule(List.of(new Slot(3, 1380, 1440), new Slot(1, 0, 60),
                new Slot(1, 120, 240)));
        var offered = new WeeklySchedule(List.of(new Slot(3, 1350, 1410), new Slot(1, 0, 300),
                new Slot(3, 1410, 1440)));
        assertThat(job.coveredBy(offered)).isEqualTo(Coverage.FULL);
    }

    /** 긴 구간의 가운데 1분이라도 비면 완전 일치로 볼 수 없다. */
    @Test
    void minuteGapIsPartial() {
        var job = new WeeklySchedule(List.of(new Slot(1, 960, 1200)));
        var offered = new WeeklySchedule(List.of(new Slot(1, 960, 1080), new Slot(1, 1081, 1200)));
        assertThat(job.coveredBy(offered)).isEqualTo(Coverage.PARTIAL);
    }

    /** 다른 요일과 경계 시각만 공유하는 구간은 근무 가능 시간이 아니다. */
    @Test
    void otherWeekdaysAndTouchingEndpointsNeverOverlap() {
        var job = new WeeklySchedule(List.of(new Slot(2, 960, 1200)));
        var offered = new WeeklySchedule(List.of(new Slot(1, 960, 1200), new Slot(2, 900, 960),
                new Slot(2, 1200, 1320)));
        assertThat(job.coveredBy(offered)).isEqualTo(Coverage.NONE);
    }

    /** 한 시간표 안에서 중첩된 구간은 분을 중복 계산하게 되므로 입력 시 거절한다. */
    @Test
    void overlappingOrInvalidInputIsRejected() {
        assertThatThrownBy(() -> new WeeklySchedule(List.of(new Slot(1, 10, 20), new Slot(1, 19, 30))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Slot(0, 0, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Slot(1, 0, 1441)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Slot(2, 90, 90)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WeeklySchedule(List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
