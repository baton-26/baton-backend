package baton.batonback.matching.domain.policy;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 구직 중인 강사의 희망 조건이다. 원 단위 희망액은 입력한 급여 단위별로만 제공한다. */
public record InstructorCriteria(Set<SubjectGrade> teaching, Set<String> workTypes, Set<String> regions,
        WeeklySchedule schedule, WorkPeriod period, Map<String, Long> minimumPay,
        int careerMonths, Set<String> extraDuties, Set<String> negotiable) {

    /** 과목과 수강 대상을 한 쌍으로 보존한다. */
    public record SubjectGrade(String subject, String grade) {

        /** 과목이나 수강 대상이 빠진 조합은 비교할 수 없다. */
        public SubjectGrade {
            Objects.requireNonNull(subject);
            Objects.requireNonNull(grade);
        }
    }

    /** 검증을 마친 프로필의 사본을 만든다. 협의 항목은 NEGOTIABLE인 키의 집합이다. */
    public InstructorCriteria {
        teaching = Set.copyOf(teaching);
        workTypes = Set.copyOf(workTypes);
        regions = Set.copyOf(regions);
        Objects.requireNonNull(schedule);
        Objects.requireNonNull(period);
        minimumPay = Map.copyOf(minimumPay);
        extraDuties = Set.copyOf(extraDuties);
        negotiable = Set.copyOf(negotiable);
        if (teaching.isEmpty() || workTypes.isEmpty() || regions.isEmpty() || careerMonths < 0
                || minimumPay.isEmpty() || minimumPay.values().stream().anyMatch(amount -> amount <= 0)) {
            throw new IllegalArgumentException("구직에 필요한 강사 조건을 확인해 주세요.");
        }
    }

    /** 시군구 전체를 선택한 경우에만 같은 시군구의 다른 동까지 허용한다. */
    boolean acceptsRegion(JobCriteria job) {
        return regions.contains(job.workRegionId()) || regions.contains(job.districtId());
    }

    /** 희망 조건 전체가 로그에 남지 않게 한다. */
    @Override
    public String toString() {
        return "InstructorCriteria[가림]";
    }
}
