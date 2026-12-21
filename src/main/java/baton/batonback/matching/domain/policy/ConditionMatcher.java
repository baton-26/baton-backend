package baton.batonback.matching.domain.policy;

import baton.batonback.matching.domain.policy.ConditionMatch.Difference;
import baton.batonback.matching.domain.policy.ConditionMatch.Reason;
import baton.batonback.matching.domain.policy.InstructorCriteria.SubjectGrade;
import java.util.ArrayList;
import java.util.List;

/** 공고 한 건과 강사 한 명에 한해 조건별 차이를 모은다. DB 조회나 알림 발송은 하지 않는다. */
public final class ConditionMatcher {

    private final JobCriteria job;
    private final InstructorCriteria instructor;
    private final List<Difference> differences = new ArrayList<>();

    /** 요청마다 결과를 독립적으로 계산한다. */
    private ConditionMatcher(JobCriteria job, InstructorCriteria instructor) {
        this.job = job;
        this.instructor = instructor;
    }

    /** 모든 차이를 기록한 뒤 한 가지라도 조정할 수 없는 조건이 있는지 판단한다. */
    public static ConditionMatch compare(JobCriteria job, InstructorCriteria instructor) {
        var matcher = new ConditionMatcher(job, instructor);
        matcher.compareTeaching();
        matcher.compareSchedule();
        matcher.comparePay();
        matcher.compareWork();
        matcher.comparePeriod();
        return new ConditionMatch(matcher.differences);
    }

    /** 과목별 담당 대상이 서로 섞이지 않도록 공고가 요구한 조합 각각을 조회한다. */
    private void compareTeaching() {
        int common = 0;
        boolean needsReview = false;
        for (String subject : job.subjects()) {
            for (String grade : job.grades()) {
                if (instructor.teaching().contains(new SubjectGrade(subject, grade))) {
                    common++;
                    // 기타 과목은 동일한 코드라도 실제 수업이 다를 수 있다.
                    if ("OTHER".equals(subject)) {
                        needsReview = true;
                    }
                }
            }
        }
        if (common == 0) {
            exclude(Reason.NO_COMMON_TEACHING);
        } else if (common < job.subjects().size() * job.grades().size()) {
            assess(Reason.PARTIAL_TEACHING, negotiable("teaching"));
        }
        if (needsReview) {
            differences.add(new Difference(Reason.OTHER_SUBJECT, false));
        }
    }

    /** 수업 가능한 시간이 전혀 없으면 시간 협의 여부에 관계없이 제외한다. */
    private void compareSchedule() {
        switch (job.schedule().coveredBy(instructor.schedule())) {
            case NONE -> exclude(Reason.NO_COMMON_TIME);
            case PARTIAL -> assess(Reason.PARTIAL_TIME, negotiable("schedule"));
            case FULL -> { /* 필요한 모든 시간을 포함한다. */ }
        }
    }

    /** 같은 단위의 희망액과 공고 상한을 비교한다. 다른 단위의 금액은 환산하지 않는다. */
    private void comparePay() {
        Long minimum = instructor.minimumPay().get(job.payUnit());
        if (minimum == null) {
            exclude(Reason.PAY_UNIT_MISSING);
            return;
        }
        long gap = minimum - job.payMax();
        if (gap > 0) {
            // 정수 원 단위이므로 상한을 먼저 나누면 곱셈 오버플로와 부동소수점 반올림을 피할 수 있다.
            Reason reason = gap <= job.payMax() / 10
                    ? Reason.PAY_WITHIN_TEN_PERCENT : Reason.PAY_ABOVE_TEN_PERCENT;
            assess(reason, negotiable("pay"));
        }
    }

    /** 근무지는 강사의 이동 범위, 최소 경력은 학원의 요구 수준을 조정할 수 있다. */
    private void compareWork() {
        if (!instructor.workTypes().contains(job.workType()) && !instructor.workTypes().contains("NEGOTIABLE")) {
            exclude(Reason.WORK_TYPE);
        }
        if (!instructor.acceptsRegion(job)) {
            assess(Reason.REGION, instructor.negotiable().contains("region"));
        }
        if (instructor.careerMonths() < job.minCareerMonths()) {
            assess(Reason.CAREER, job.negotiable().contains("career"));
        }
        // NONE은 수업 외에 맡길 일이 없다는 뜻이며, 강사에게 필요한 역량이 아니다.
        if (!job.extraDuties().contains("NONE") && !instructor.extraDuties().containsAll(job.extraDuties())) {
            assess(Reason.DUTIES, negotiable("duties"));
        }
    }

    /** 장단기와 종료일의 조정 가능 여부는 공고에서, 시작일 협의는 양측의 전용 설정에서 읽는다. */
    private void comparePeriod() {
        WorkPeriod required = job.period();
        WorkPeriod available = instructor.period();
        boolean instructorStartsTooLate = required.endsBeforeStartOf(available);
        boolean jobStartsTooLate = available.endsBeforeStartOf(required);
        // 종료일이 지난 다음에 시작한다면 늦게 시작하는 쪽이 일정을 옮길 수 있어야 한다.
        if ((instructorStartsTooLate && !available.startNegotiable())
                || (jobStartsTooLate && !required.startNegotiable())) {
            exclude(Reason.NO_COMMON_PERIOD);
            return;
        }
        boolean flexibleTerm = job.negotiable().contains("term");
        if (!required.acceptsType(available)) {
            assess(Reason.PERIOD_TYPE, flexibleTerm);
        }
        if (instructorStartsTooLate || jobStartsTooLate || available.startsAfter(required)) {
            assess(Reason.START_DATE, required.startNegotiable() || available.startNegotiable());
        }
        if (available.endsBefore(required)) {
            assess(Reason.END_DATE, flexibleTerm);
        }
    }

    /** 양쪽 모두 선택할 수 있는 조건은 한쪽만 조정 의향을 밝혀도 된다. */
    private boolean negotiable(String key) {
        return job.negotiable().contains(key) || instructor.negotiable().contains(key);
    }

    /** 다른 조건이 맞아도 추천할 수 없는 사유를 추가한다. */
    private void exclude(Reason reason) {
        differences.add(new Difference(reason, true));
    }

    /** 조정 가능한 차이는 화면에 알릴 항목으로 남기고 필수 조건 충돌만 추천에서 제외한다. */
    private void assess(Reason reason, boolean canAdjust) {
        differences.add(new Difference(reason, !canAdjust));
    }
}
