package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.policy.RecommendationRank.Gap;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 자유 문구, 학원·회원 번호, 비교 키가 들어갈 수 없는 추천 당시 양쪽 조건이다. */
public record AnonymousSnapshot(Offer offer, Preference preference, List<Gap> gaps) {

    /** 공고와 강사 조건이 바뀌어도 이전 회차의 차이는 그대로 유지한다. */
    public AnonymousSnapshot {
        gaps = List.copyOf(gaps);
    }

    /** 요일과 자정 기준 시간 구간이다. */
    public record Slot(int weekday, int startMin, int endMin) {}

    /** 장단기와 시작일 조정 가능 여부를 구분한다. */
    public record Period(String type, LocalDate start, boolean flexibleStart, LocalDate end) {}

    /** 학원에서 요구하는 근무 조건이다. */
    public record Offer(List<String> subjects, List<String> grades, String workType, String region,
            List<Slot> slots, Period period, String payUnit, long payMin, long payMax,
            int minCareerMonths, List<String> duties, Map<String, String> adjustments) {}

    /** 과목마다 가능한 학년을 별도로 보존한다. */
    public record Teaching(String subject, String grade) {}

    /** 강사의 구조화된 희망 조건이다. */
    public record Preference(List<Teaching> teaching, List<String> regions, List<String> workTypes,
            List<Slot> slots, Period period, Map<String, Long> minimumPay, int careerMonths,
            List<String> duties, Map<String, String> adjustments) {}

    /** 로그에 조건 사본을 출력하지 않는다. */
    @Override
    public String toString() {
        return "AnonymousSnapshot[가림]";
    }
}
