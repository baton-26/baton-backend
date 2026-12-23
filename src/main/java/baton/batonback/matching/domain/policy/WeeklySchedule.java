package baton.batonback.matching.domain.policy;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** 검증된 한 주의 반복 시간표다. 요일 안에서 겹치지 않는 구간만 받는다. */
public final class WeeklySchedule {

    /** 요일은 월요일 1부터 일요일 7까지, 시각은 자정부터 센 분이다. 종료 분은 포함하지 않는다. */
    public record Slot(int weekday, int startMin, int endMin) {

        /** 하루를 넘어가는 근무는 요일별 두 구간으로 나누어 입력한다. */
        public Slot {
            if (weekday < 1 || weekday > 7 || startMin < 0 || startMin >= endMin || endMin > 1440) {
                throw new IllegalArgumentException("요일과 시간 구간을 확인해 주세요.");
            }
        }

        /** 요일이 같을 때 실제로 함께 일할 수 있는 분만 센다. */
        private int overlapMinutes(Slot other) {
            if (weekday != other.weekday) {
                return 0;
            }
            return Math.max(0, Math.min(endMin, other.endMin) - Math.max(startMin, other.startMin));
        }
    }

    /** 강사의 시간이 공고 시간을 얼마나 포함하는지 구분한다. */
    enum Coverage {
        FULL, PARTIAL, NONE
    }

    private final List<Slot> slots;
    private final int totalMinutes;

    /** 입력 순서와 무관하게 정렬하고, 같은 분이 두 번 계산되지 않게 한다. */
    public WeeklySchedule(Collection<Slot> intervals) {
        slots = intervals.stream().sorted(Comparator.comparingInt(Slot::weekday)
                .thenComparingInt(Slot::startMin)).toList();
        if (slots.isEmpty()) {
            throw new IllegalArgumentException("최소 한 구간이 필요합니다.");
        }
        for (int i = 1; i < slots.size(); i++) {
            if (slots.get(i - 1).overlapMinutes(slots.get(i)) > 0) {
                throw new IllegalArgumentException("시간표의 구간이 겹칩니다.");
            }
        }
        totalMinutes = slots.stream().mapToInt(slot -> slot.endMin() - slot.startMin()).sum();
    }

    /** 먼저 끝나는 구간부터 넘겨 양쪽 시간표를 한 번씩만 훑는다. 인접한 두 구간은 연속으로 인정한다. */
    Coverage coveredBy(WeeklySchedule available) {
        int requiredIndex = 0;
        int availableIndex = 0;
        int covered = 0;
        while (requiredIndex < slots.size() && availableIndex < available.slots.size()) {
            Slot required = slots.get(requiredIndex);
            Slot offered = available.slots.get(availableIndex);
            covered += required.overlapMinutes(offered);
            if (required.weekday() < offered.weekday()
                    || (required.weekday() == offered.weekday() && required.endMin() <= offered.endMin())) {
                requiredIndex++;
            } else {
                availableIndex++;
            }
        }
        if (covered == 0) {
            return Coverage.NONE;
        }
        return covered == totalMinutes ? Coverage.FULL : Coverage.PARTIAL;
    }
}
