package baton.batonback.job.domain;

/** 매주 한 요일에 반복하는 근무 구간이다. 누락한 시작 시각과 자정(0분)을 구별한다. */
public record JobSlot(Integer weekday, Integer startMin, Integer endMin) {

    /** 요일과 두 시각이 모두 있어야 시간표 한 줄을 만들 수 있다. */
    void validate() {
        JobChecks.require(weekday != null && weekday >= 1 && weekday <= 7
                && startMin != null && endMin != null && startMin >= 0
                && startMin < endMin && endMin <= 1440, "details.conditions.slots");
    }

    /** 바로 앞의 종료 분과 다음 시작 분이 같으면 겹치지 않는다. */
    boolean overlaps(JobSlot previous) {
        return previous.weekday.equals(weekday) && previous.endMin > startMin;
    }
}
