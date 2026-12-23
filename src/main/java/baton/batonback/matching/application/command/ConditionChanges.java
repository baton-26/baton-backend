package baton.batonback.matching.application.command;

import baton.batonback.instructor.api.ProfileConditionChanges;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.job.api.JobConditionChanges;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.command.ConditionPlan.Item;
import baton.batonback.matching.application.query.Candidate;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase.Current;
import baton.batonback.matching.domain.matchcase.MatchCase.Side;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.matching.domain.policy.ConditionImpact.Action;
import baton.batonback.matching.domain.policy.ConditionImpact;
import baton.batonback.region.api.Regions;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 조건 주체가 연 트랜잭션 안에서 최신 매칭과 변경안을 대조한다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ConditionChanges implements JobConditionChanges, ProfileConditionChanges {

    private final MatchRepository matches;
    private final InterviewSchedules schedules;
    private final RecommendationJobs jobs;
    private final RecommendationInstructors teachers;
    private final Regions regions;
    private final RecommendationAccess access;
    private final JsonMapper json;
    private final Clock clock;
    private final ApplyConditions writer;
    private final ApplicationEventPublisher events;

    @Value("${baton.matching.reconfirmation-period:PT48H}")
    private Duration period;

    /** 공고의 모든 진행 중인 조합을 한 시점에 비교한다. */
    @Override
    public JobConditionChanges.Impact preview(JobConditionChanges.Revision edit, Instant now) {
        var plan = plan(edit, null, now, false);
        return new JobConditionChanges.Impact(plan.confirmation(), plan.count(Action.RECONFIRM), plan.count(Action.END),
                plan.count(Action.KEEP), plan.count(Action.CANCEL), plan.visible().stream().map(item ->
                new JobConditionChanges.Target(item.number(), item.impact().action().name(), item.impact().expiresAt())).toList());
    }

    /** 여러 학원에 걸친 강사의 진행 상태를 같은 규칙으로 비교한다. */
    @Override
    public ProfileConditionChanges.Impact preview(ProfileConditionChanges.Revision edit, Instant now) {
        var plan = plan(null, edit, now, false);
        return new ProfileConditionChanges.Impact(plan.confirmation(), plan.count(Action.RECONFIRM), plan.count(Action.END),
                plan.count(Action.KEEP), plan.count(Action.CANCEL), plan.visible().stream().map(item ->
                new ProfileConditionChanges.Target(item.number(), item.impact().action().name(), item.impact().expiresAt())).toList());
    }

    /** 조건 변경이 없는 경우 전체 대조를 건너뛴다. 확인값은 정규화한 입력과 영향을 받는 건에만 묶는다. */
    private ConditionPlan plan(JobConditionChanges.Revision job, ProfileConditionChanges.Revision teacher,
            Instant now, boolean lock) {
        var jobId = job == null ? null : job.id();
        var teacherId = teacher == null ? null : teacher.id();
        var items = new ArrayList<Item>();
        if (job != null ? job.changed() : teacher.changed()) {
            var targets = matches.activeIds(jobId, teacherId).stream()
                    .map(id -> lock ? matches.lockCurrent(id) : matches.current(id))
                    .map(java.util.Optional::orElseThrow).toList();
            // 응답과 일정 확정이 끝나기를 기다리던 중 기한이 지났을 수 있다.
            if (lock) now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            for (var current : targets) {
                var item = assess(current, job, teacher, now, lock);
                if (item != null) items.add(item);
            }
        }
        var at = now;
        var keys = items.stream().filter(item -> item.impact().action() != Action.EXPIRE)
                .map(item -> item.key(at)).toList();
        var form = job == null ? teacher.formKey() : job.formKey();
        var bytes = json.writeValueAsBytes(new Object[]{jobId, teacherId, form, period, keys});
        return new ConditionPlan(UUID.nameUUIDFromBytes(bytes).toString(), List.copyOf(items), now);
    }

    /** 과거 면접과 종료 회차를 제외하고 현재 유효한 두 조건을 기준으로 판단한다. */
    private Item assess(Current current, JobConditionChanges.Revision job, ProfileConditionChanges.Revision teacher,
            Instant now, boolean lock) {
        var match = current.match();
        if (current.due(now)) return new Item(current, null, null, null, new ConditionImpact(Action.EXPIRE, null), false);
        if (!current.open() && (!current.matched() || current.hiringOutcome() != null)) return null;
        var schedule = current.matched()
                ? (lock ? schedules.lock(match.id()) : schedules.current(match.id())).orElseThrow() : null;
        if (schedule != null && !schedule.canCancel(now)) return null;

        var oldJob = job == null ? jobs.forChange(match.jobId()) : job.before();
        var oldProfile = teacher == null ? teachers.forChange(match.instructor()) : teacher.before();
        var opening = job == null ? oldJob : job.after();
        var profile = teacher == null ? oldProfile : teacher.after();
        if (profile == null || oldProfile == null) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        var before = Candidate.compare(match.owner(), oldJob, Candidate.criteria(oldJob, regions.district(oldJob.region())), oldProfile);
        var after = Candidate.compare(match.owner(), opening, Candidate.criteria(opening, regions.district(opening.region())), profile);
        boolean restricted = schedule == null && !access.allowed(match, now);
        var impact = schedule == null
                ? ConditionImpact.response(!restricted && after.comparison().eligible(), now, opening.closesAt(), period)
                : ConditionImpact.interview(RankedCandidate.offer(oldJob), RankedCandidate.offer(opening),
                        RankedCandidate.preference(oldProfile), RankedCandidate.preference(profile), after.comparison());
        return new Item(current, before, after, schedule, impact, restricted);
    }

    /** 모집 중이거나 중지한 공고의 중요 조건은 대상이 없을 때도 확인을 거친다. */
    @Override
    public void apply(JobConditionChanges.Revision edit, String confirmation, Instant now) {
        var plan = plan(edit, null, now, true);
        writer.apply(plan, Side.OWNER, confirmation, edit.changed());
        // 공고 조건이 완화되면 기존 매칭이 0건이어도 새로운 후보가 생길 수 있다.
        if (edit.changed() && plan.count(Action.EXPIRE) == 0) events.publishEvent(new Vacancy(edit.id()));
    }

    /** 강사 저장은 커밋 뒤 InstructorConditionsChanged로 모든 공고의 빈자리를 확인한다. */
    @Override
    public void apply(ProfileConditionChanges.Revision edit, String confirmation, Instant now) {
        var plan = plan(null, edit, now, true);
        writer.apply(plan, Side.INSTRUCTOR, confirmation, !plan.visible().isEmpty());
    }
}
