package baton.batonback.matching.domain.policy;

import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Offer;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Preference;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** 진행 중인 추천과 면접에 서로 다른 조건 변경 규칙을 적용한다. */
public record ConditionImpact(Action action, Instant expiresAt) {

    /** 만료는 새 조건 때문에 종료한 건수에 넣지 않는다. */
    public enum Action { RECONFIRM, END, KEEP, CANCEL, EXPIRE }

    /** 재응답 시간은 야간 발송 대기와 무관하게 저장 시각부터 계산한다. */
    public static ConditionImpact response(boolean eligible, Instant now, Instant closesAt, Duration period) {
        if (!period.isPositive()) throw new IllegalArgumentException("재응답 기간은 양수여야 합니다.");
        if (!now.isBefore(closesAt)) return new ConditionImpact(Action.EXPIRE, null);
        if (!eligible) return new ConditionImpact(Action.END, null);
        var until = now.plus(period);
        return new ConditionImpact(Action.RECONFIRM, until.isBefore(closesAt) ? until : closesAt);
    }

    /** 기존 면접은 이번에 바뀐 항목이 양쪽 필수 조건에 어긋나는 경우에만 취소한다. */
    public static ConditionImpact interview(Offer oldJob, Offer job, Preference oldTeacher, Preference teacher,
            ConditionMatch comparison) {
        var change = new Changes(oldJob, job, oldTeacher, teacher);
        boolean cancel = comparison.differences().stream().filter(ConditionMatch.Difference::blocking)
                .anyMatch(difference -> change.conflicts(difference.reason()));
        return new ConditionImpact(cancel ? Action.CANCEL : Action.KEEP, null);
    }

    /** 대조 사유별로 영향을 주는 입력과 해당 협의 설정만 본다. */
    private record Changes(Offer before, Offer job, Preference previous, Preference teacher) {

        /** 신규 추천에서 공통 과목이나 시간이 없으면 탈락해도 이미 잡은 면접은 협의 가능성을 존중한다. */
        private boolean conflicts(ConditionMatch.Reason reason) {
            return switch (reason) {
                case NO_COMMON_TEACHING, PARTIAL_TEACHING -> required("teaching")
                        && (changed("teaching") || !before.subjects().equals(job.subjects())
                        || !before.grades().equals(job.grades()) || !previous.teaching().equals(teacher.teaching()));
                case NO_COMMON_TIME, PARTIAL_TIME -> required("schedule")
                        && (changed("schedule") || !before.slots().equals(job.slots())
                        || !previous.slots().equals(teacher.slots()));
                case PAY_UNIT_MISSING, PAY_WITHIN_TEN_PERCENT, PAY_ABOVE_TEN_PERCENT -> required("pay")
                        && (changed("pay") || !before.payUnit().equals(job.payUnit()) || before.payMax() != job.payMax()
                        || !Objects.equals(previous.minimumPay().get(job.payUnit()), teacher.minimumPay().get(job.payUnit())));
                case WORK_TYPE -> !before.workType().equals(job.workType()) || !previous.workTypes().equals(teacher.workTypes());
                case REGION -> changed("region") || !before.region().equals(job.region())
                        || !previous.regions().equals(teacher.regions());
                case CAREER -> changed("career") || before.minCareerMonths() != job.minCareerMonths()
                        || previous.careerMonths() != teacher.careerMonths();
                case DUTIES -> changed("duties") || !before.duties().equals(job.duties())
                        || !previous.duties().equals(teacher.duties());
                case PERIOD_TYPE, END_DATE, START_DATE, NO_COMMON_PERIOD -> periodConflict(reason);
                case OTHER_SUBJECT -> false;
            };
        }

        /** 시작일 협의와 계약 기간 협의를 구분한다. */
        private boolean periodConflict(ConditionMatch.Reason reason) {
            boolean start = reason == ConditionMatch.Reason.START_DATE || reason == ConditionMatch.Reason.NO_COMMON_PERIOD;
            if (start && (job.period().flexibleStart() || teacher.period().flexibleStart())) return false;
            if (!start && !required("term")) return false;
            return !before.period().equals(job.period()) || !previous.period().equals(teacher.period()) || changed("term");
        }

        /** 양쪽에 해당 설정이 있을 때 한쪽이라도 협의할 수 있으면 기존 면접을 유지한다. */
        private boolean required(String key) {
            return !"NEGOTIABLE".equals(job.adjustments().get(key))
                    && !"NEGOTIABLE".equals(teacher.adjustments().get(key));
        }

        /** 조건 값이 그대로여도 협의 가능 여부가 바뀌면 다시 판단한다. */
        private boolean changed(String key) {
            return !Objects.equals(before.adjustments().get(key), job.adjustments().get(key))
                    || !Objects.equals(previous.adjustments().get(key), teacher.adjustments().get(key));
        }
    }
}
