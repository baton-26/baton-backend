package baton.batonback.instructor.domain;

/** 자정부터의 분으로 표현한 한 요일의 가능한 시간이다. 종료 시각 자체는 포함하지 않는다. */
public record WeeklySlot(int weekday, int startMin, int endMin) {

    /** 일요일 다음 날까지 이어지는 시간은 두 건으로 나눠야 한다. */
    void validate() {
        ProfileChecks.require(weekday >= 1 && weekday <= 7 && startMin >= 0
                && startMin < endMin && endMin <= 1440, "slots");
    }

    /** 시작 시각 순으로 정렬한 바로 앞 구간과의 겹침을 확인한다. */
    boolean overlaps(WeeklySlot previous) {
        return previous.weekday == weekday && previous.endMin > startMin;
    }
}
