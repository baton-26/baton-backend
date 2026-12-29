package baton.batonback.matching.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.application.command.InterviewDecisions.Result;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Event;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import baton.batonback.platform.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 어느 한쪽이 일정을 해제하거나 면접을 취소한 사실을 상대에게만 알린다. */
@Service
@Transactional
@RequiredArgsConstructor
public class InterviewChanges {

    private final InterviewLock lock;
    private final InterviewSchedules schedules;
    private final DisclosureEndings endings;
    private final MatchRepository matches;
    private final MatchNotifications notifications;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 원장의 새 제시 전 같은 당사자의 재전송은 이미 생성된 회차로 응답한다. */
    public Result reschedule(CurrentUser user, UUID id, Seen seen) {
        var locked = lock.acquire(user, id);
        var schedule = locked.schedule();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        locked.current().requireMatched();
        if (schedule.version() == seen.version() + 1 && schedule.slots().isEmpty()
                && schedules.recorded(id, schedule.version(), user.id(), Event.INTERVIEW_RESCHEDULED)) {
            return Result.of(id, schedule, now);
        }
        var next = locked.current().reschedule(schedule, seen, now);
        recordChange(locked.current().match(), user.id(), next, Event.INTERVIEW_RESCHEDULED, now);
        return Result.of(id, next, now);
    }

    /** 면접과 매칭을 함께 종료하고 커밋 뒤에만 빈자리 보충을 시작한다. */
    public Result cancel(CurrentUser user, UUID id, Seen seen) {
        var locked = lock.forCancellation(user, id);
        var schedule = locked.schedule();
        var match = locked.current().match();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (match.state() == MatchCase.State.CLOSED && "CANCELLED".equals(schedule.state())
                && schedule.version() == seen.version()
                && schedules.recorded(id, schedule.version(), user.id(), Event.INTERVIEW_CANCELLED)) {
            return Result.of(id, schedule, now);
        }
        var next = locked.current().cancel(schedule, seen, now);
        matches.closeInterview(id, now);
        recordChange(match, user.id(), next, Event.INTERVIEW_CANCELLED, now);
        events.publishEvent(new Vacancy(match.jobId()));
        return Result.of(id, next, now);
    }

    /** 이력과 감사 기록에는 장소·연락처를 남기지 않는다. */
    private void recordChange(MatchCase match, UUID actor, InterviewSchedule next, Event event, Instant now) {
        var id = schedules.update(match.id(), next, actor, event, now);
        boolean cancelled = event == Event.INTERVIEW_CANCELLED;
        endings.end(match, actor, cancelled ? End.MATCH_CLOSED : End.SCHEDULE_CHANGED, now);
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.INTERVIEW, match.id(),
                cancelled ? AuditTrail.Action.CANCEL : AuditTrail.Action.RESCHEDULE,
                AuditTrail.Purpose.INTERVIEW_SCHEDULING, AuditTrail.Result.SUCCESS));
        var recipient = actor.equals(match.owner()) ? match.instructor() : match.owner();
        notifications.interview(match.id(), id, recipient,
                cancelled ? InterviewNotice.INTERVIEW_CANCELLED : InterviewNotice.INTERVIEW_RESCHEDULED, now);
    }
}
