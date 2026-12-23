package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.RecommendationViews.Content;
import baton.batonback.matching.application.query.RecommendationViews.Key;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.ConditionMatch.Reason;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 정보 공개 전 전용 응답이다. 사본과 다른 모듈의 조회 객체를 그대로 반환하지 않는다. */
public final class RecommendationResult {

    private static final List<String> CONDITIONS = List.of(
            "TEACHING", "SCHEDULE", "PAY", "REGION", "CAREER", "WORK_TYPE", "PERIOD", "DUTIES");

    /** 응답 객체를 만드는 정적 메서드만 제공한다. */
    private RecommendationResult() {}

    /** 담당 과목·대상처럼 함께 검토해야 하는 조건과 그 이유를 표시한다. */
    public record Adjustment(String field, List<Reason> reasons) {}

    /** 목록과 상세에 공통으로 표시할 익명 추천이다. 회원·학원 번호를 제공하지 않는다. */
    public record Summary(UUID id, UUID roundId, int matchNo, Grade grade, Instant sentAt, Instant expiresAt,
            String myIntent, String workRegionId, List<String> subjects, List<String> grades,
            List<String> matched, List<Adjustment> adjustments) {}

    /** 자정부터의 분 단위로 표시하는 주간 수업 구간이다. */
    public record Time(int weekday, int startMin, int endMin) {}

    /** 주 단위 수업의 계약 기간이다. */
    public record Term(String type, LocalDate startOn, boolean startNegotiable, LocalDate endOn) {}

    /** 개인정보가 없는 구인 조건이다. */
    public record Job(String workType, String payUnit, long payMin, long payMax, int minCareerMonths,
            List<Time> slots, Term term, List<String> extraDuties, Map<String, String> adjustments) {}

    /** 수업 가능 과목과 학년의 조합이다. */
    public record Teaching(String subject, String grade) {}

    /** 급여는 이 공고에서 대조한 단위의 희망액만 반환한다. */
    public record Teacher(List<Teaching> teaching, List<String> workTypes, Long minimumPay, int careerMonths,
            List<Time> slots, Term term, List<String> extraDuties, Map<String, String> adjustments) {}

    /** 현재 공고나 프로필이 바뀌어도 조회하는 회차의 조건을 유지한다. */
    public record Detail(Summary summary, Job job, Teacher instructor, ConditionNotice change) {}

    /** 과목과 대상 조합이 일부만 맞으면 수업 조건 전체를 협의 항목으로 표시한다. */
    static Summary summary(Key key, Content data) {
        var job = data.snapshot().offer();
        Map<String, List<Reason>> reasons = new LinkedHashMap<>();
        for (var gap : key.rank().gaps()) {
            String field = switch (gap.field()) {
                case SUBJECT, GRADE -> "TEACHING";
                default -> gap.field().name();
            };
            reasons.computeIfAbsent(field, ignored -> new ArrayList<>()).addAll(gap.reasons());
        }
        var changes = reasons.entrySet().stream()
                .map(entry -> new Adjustment(entry.getKey(), List.copyOf(entry.getValue()))).toList();
        var matched = CONDITIONS.stream().filter(field -> !reasons.containsKey(field)).toList();
        return new Summary(key.matchId(), key.roundId(), data.matchNo(), key.rank().grade(),
                data.sentAt(), data.expiresAt(), data.myIntent(), job.region(), job.subjects(), job.grades(),
                matched, changes);
    }

    /** 현재 회차의 공고·강사 조건에서 화면에 공개할 값만 고른다. */
    static Detail detail(Key key, Content data, RecommendationViews.Previous previous) {
        var change = previous == null ? null
                : ConditionNotice.of(previous.changedSide(), previous.snapshot(), data.snapshot());
        return new Detail(summary(key, data), job(data.snapshot()), instructor(data.snapshot()), change);
    }

    /** 추천과 면접에서 같은 익명 구인 조건을 제공한다. */
    static Job job(AnonymousSnapshot snapshot) {
        var job = snapshot.offer();
        var period = job.period();
        return new Job(job.workType(), job.payUnit(), job.payMin(), job.payMax(), job.minCareerMonths(),
                job.slots().stream().map(s -> new Time(s.weekday(), s.startMin(), s.endMin())).toList(),
                new Term(period.type(), period.start(), period.flexibleStart(), period.end()),
                job.duties(), job.adjustments());
    }

    /** 면접에서도 강사의 신원과 다른 급여 단위의 희망액을 공개하지 않는다. */
    static Teacher instructor(AnonymousSnapshot snapshot) {
        var teacher = snapshot.preference();
        var available = teacher.period();
        return new Teacher(teacher.teaching().stream().map(t -> new Teaching(t.subject(), t.grade())).toList(),
                teacher.workTypes(), teacher.minimumPay().get(snapshot.offer().payUnit()), teacher.careerMonths(),
                teacher.slots().stream().map(s -> new Time(s.weekday(), s.startMin(), s.endMin())).toList(),
                new Term(available.type(), available.start(), available.flexibleStart(), available.end()),
                teacher.duties(), teacher.adjustments());
    }
}
