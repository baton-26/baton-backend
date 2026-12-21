package baton.batonback.matching.domain.policy;

import java.util.Objects;
import java.util.Set;

/**
 * 모집을 시작한 공고에서 조건 대조에 필요한 값만 받는다.
 * 근무지의 시군구는 지역 모듈이 확인한 상위 코드다. 학원명, 상세 주소, 자유 입력 문구는 받지 않는다.
 */
public record JobCriteria(Set<String> subjects, Set<String> grades, String workType,
        String workRegionId, String districtId, WeeklySchedule schedule, WorkPeriod period,
        String payUnit, long payMax, int minCareerMonths, Set<String> extraDuties,
        Set<String> negotiable) {

    /** 원본의 변경과 무관하게 대조한다. 협의 항목에는 adjustments에서 NEGOTIABLE인 키만 받는다. */
    public JobCriteria {
        subjects = Set.copyOf(subjects);
        grades = Set.copyOf(grades);
        extraDuties = Set.copyOf(extraDuties);
        negotiable = Set.copyOf(negotiable);
        Objects.requireNonNull(workType);
        Objects.requireNonNull(workRegionId);
        Objects.requireNonNull(districtId);
        Objects.requireNonNull(schedule);
        Objects.requireNonNull(period);
        Objects.requireNonNull(payUnit);
        if (period.type() == WorkPeriod.Type.SHORT && period.end() == null) {
            throw new IllegalArgumentException("단기 공고는 근무 종료일이 필요합니다.");
        }
        if (subjects.isEmpty() || grades.isEmpty() || payMax <= 0 || minCareerMonths < 0) {
            throw new IllegalArgumentException("모집에 필요한 공고 조건을 확인해 주세요.");
        }
    }

    /** 공고 조건 전체가 로그에 남지 않게 한다. */
    @Override
    public String toString() {
        return "JobCriteria[가림]";
    }
}
