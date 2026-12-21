package baton.batonback.matching.domain.policy;

import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Offer;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Preference;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Teaching;
import baton.batonback.matching.domain.policy.ConditionMatch.Reason;
import baton.batonback.matching.domain.policy.RecommendationRank.Field;
import baton.batonback.matching.domain.policy.RecommendationRank.Gap;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/** 대조 결과를 협의해야 할 항목으로 묶는다. 비교 단위가 다른 항목끼리 수치를 합산하지 않는다. */
public final class RecommendationGaps {

    /** 입력 조건과 사유를 묶어 계산하며 매칭 상태를 보관하지 않는다. */
    private RecommendationGaps() {}

    /** 대조 단계에서 이미 제외된 후보에는 정렬 순서를 만들지 않는다. */
    public static List<Gap> from(ConditionMatch comparison, Offer job, Preference teacher) {
        if (!comparison.eligible()) throw new IllegalArgumentException("추천할 수 없는 조합입니다.");
        var groups = new EnumMap<Field, List<Reason>>(Field.class);
        for (var difference : comparison.differences()) {
            var reason = difference.reason();
            Field field = switch (reason) {
                case PAY_WITHIN_TEN_PERCENT, PAY_ABOVE_TEN_PERCENT -> Field.PAY;
                case PARTIAL_TIME -> Field.SCHEDULE;
                case REGION -> Field.REGION;
                case OTHER_SUBJECT -> Field.SUBJECT;
                case PARTIAL_TEACHING -> missingSubject(job, teacher) ? Field.SUBJECT : Field.GRADE;
                case PERIOD_TYPE, START_DATE, END_DATE -> Field.PERIOD;
                case CAREER -> Field.CAREER;
                case DUTIES -> Field.DUTIES;
                default -> throw new IllegalArgumentException("조율할 수 없는 조건입니다.");
            };
            groups.computeIfAbsent(field, key -> new ArrayList<>()).add(reason);
        }
        return groups.entrySet().stream().map(e -> new Gap(e.getKey(),
                distance(e.getKey(), job, teacher), e.getValue())).toList();
    }

    /** 담당할 수 없는 과목과 담당 과목에서 일부 학년만 빠지는 경우를 구분한다. */
    private static boolean missingSubject(Offer job, Preference teacher) {
        return job.subjects().stream().anyMatch(s -> teacher.teaching().stream().noneMatch(t -> t.subject().equals(s)));
    }

    /** 숫자로 구분할 수 없는 차이는 동일하게 취급한다. */
    private static long distance(Field field, Offer job, Preference teacher) {
        return switch (field) {
            case PAY -> teacher.minimumPay().get(job.payUnit()) - job.payMax();
            case SCHEDULE -> missingMinutes(job, teacher);
            case SUBJECT, GRADE -> job.subjects().stream().flatMap(s -> job.grades().stream()
                    .map(g -> new Teaching(s, g))).filter(t -> !teacher.teaching().contains(t)).count();
            case CAREER -> job.minCareerMonths() - teacher.careerMonths();
            case PERIOD -> days(job.period().start(), teacher.period().start())
                    + days(teacher.period().end(), job.period().end());
            case DUTIES -> job.duties().stream().filter(d -> !teacher.duties().contains(d)).count();
            case REGION -> 1;
        };
    }

    /** 날짜를 지정하지 않은 협의 조건에는 임의의 날짜를 넣지 않는다. */
    private static long days(java.time.LocalDate start, java.time.LocalDate end) {
        return start == null || end == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(start, end));
    }

    /** 양측의 시간표는 같은 요일에 중복 구간이 없으므로 실제 겹치는 분을 빼면 된다. */
    private static int missingMinutes(Offer job, Preference teacher) {
        int minutes = 0;
        for (var required : job.slots()) {
            minutes += required.endMin() - required.startMin();
            for (var slot : teacher.slots()) {
                if (slot.weekday() != required.weekday()) continue;
                minutes -= Math.max(0, Math.min(required.endMin(), slot.endMin())
                        - Math.max(required.startMin(), slot.startMin()));
            }
        }
        return minutes;
    }
}
