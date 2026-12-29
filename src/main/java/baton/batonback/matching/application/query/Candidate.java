package baton.batonback.matching.application.query;

import baton.batonback.instructor.api.RecommendationInstructors.Profile;
import baton.batonback.job.api.RecommendationJobs.Opening;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Offer;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Period;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Preference;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Slot;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Teaching;
import baton.batonback.matching.domain.policy.ConditionMatch;
import baton.batonback.matching.domain.policy.ConditionMatcher;
import baton.batonback.matching.domain.policy.InstructorCriteria;
import baton.batonback.matching.domain.policy.JobCriteria;
import baton.batonback.matching.domain.policy.WeeklySchedule;
import baton.batonback.matching.domain.policy.WorkPeriod;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 매칭 내부에서만 쓰는 후보와 대조 결과다. ID는 익명 조건 사본에 넣지 않는다. */
public record Candidate(UUID owner, Opening job, Profile instructor, ConditionMatch comparison) {

    /** 강사별로 새로 계산할 필요가 없는 공통 근무 조건을 준비한다. */
    public static JobCriteria criteria(Opening job, String district) {
        var slots = job.slots().stream().map(s -> new WeeklySchedule.Slot(s.weekday(), s.startMin(), s.endMin()));
        return new JobCriteria(Set.copyOf(job.subjects()), Set.copyOf(job.grades()), job.workType(), job.region(),
                district, new WeeklySchedule(slots.toList()), new WorkPeriod(WorkPeriod.Type.valueOf(job.term()),
                job.start(), job.flexibleStart(), job.end()), job.payUnit(), job.payMax(), job.career(),
                Set.copyOf(job.duties()), negotiable(job.adjustments()));
    }

    /** 과목과 담당 대상의 연결을 유지한 채 6-1의 정책으로 비교한다. */
    public static Candidate compare(UUID owner, Opening job, JobCriteria criteria, Profile p) {
        var subjects = p.teaching().stream().map(t -> new InstructorCriteria.SubjectGrade(t.subject(), t.grade()))
                .collect(Collectors.toSet());
        var slots = p.slots().stream().map(s -> new WeeklySchedule.Slot(s.weekday(), s.startMin(), s.endMin()));
        var instructor = new InstructorCriteria(subjects, Set.copyOf(p.workTypes()), Set.copyOf(p.regions()),
                new WeeklySchedule(slots.toList()), new WorkPeriod(WorkPeriod.Type.valueOf(p.term()), p.start(),
                p.flexibleStart(), p.end()), p.minimumPay(), p.career(), Set.copyOf(p.duties()), negotiable(p.adjustments()));
        return new Candidate(owner, job, p, ConditionMatcher.compare(criteria, instructor));
    }

    /** 명시적으로 협의 가능하다고 한 항목만 허용한다. */
    private static Set<String> negotiable(Map<String, String> values) {
        return values.entrySet().stream().filter(entry -> "NEGOTIABLE".equals(entry.getValue()))
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
    }

    /** 공고에서 비교 가능한 값만 복사한다. */
    public static Offer offer(Opening j) {
        return new Offer(j.subjects(), j.grades(), j.workType(), j.region(),
                j.slots().stream().map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList(),
                new Period(j.term(), j.start(), j.flexibleStart(), j.end()), j.payUnit(), j.payMin(),
                j.payMax(), j.career(), j.duties(), j.adjustments());
    }

    /** 강사의 희망 조건과 시간표를 비교 형식으로 바꾼다. */
    public static Preference preference(Profile p) {
        return new Preference(p.teaching().stream().map(t -> new Teaching(t.subject(), t.grade())).toList(),
                p.regions(), p.workTypes(), p.slots().stream()
                .map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList(),
                new Period(p.term(), p.start(), p.flexibleStart(), p.end()), p.minimumPay(), p.career(),
                p.duties(), p.adjustments());
    }

    /** 후보와 연결된 두 계정과 조건을 함께 기록하지 않는다. */
    @Override
    public String toString() {
        return "Candidate[가림]";
    }
}
