package baton.batonback.matching.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.application.query.InterviewAccess;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 실제 진행 기록, 후속 일정, 동의 종료, 감사와 서비스 알림을 함께 커밋한다. */
@Service
@RequiredArgsConstructor
public class InterviewAttendance {

    private final OutcomeLock lock;
    private final InterviewAccess access;
    private final InterviewSchedules schedules;
    private final DisclosureEndings endings;
    private final AuditTrail audit;
    private final MatchNotifications notifications;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 미진행 사유는 응답에 포함하지 않는다. 회차는 처리 후 현재 값이다. */
    public record Result(Attendance.Status status, Attendance.Next next, int scheduleVersion) {}

    /** 종료한 일정의 재전송은 원래 처리자가 같은 요청을 보낸 경우에만 허용한다. */
    @Transactional
    public Result record(CurrentUser user, UUID id, Attendance input) {
        var locked = lock.acquire(lock.reporter(user, id));
        var schedule = locked.schedule();
        var match = locked.current().match();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int version = input.scheduleVersion() + (input.rescheduling() ? 1 : 0);
        var result = new Result(input.status(), input.next(), version);
        if (schedule.version() == version && (!input.rescheduling() || schedule.slots().isEmpty())
                && schedules.alreadyRecorded(id, user.id(), input)) return result;

        var next = locked.current().attend(schedule, input, now);
        // 이미 끝난 면접은 사실대로 기록하되 제외·차단 상태에서 새 일정을 열지는 않는다.
        if (input.rescheduling() && access.approvedAcademy(match, now) == null) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        var event = schedules.record(id, user.id(), input, next, now);
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.INTERVIEW, id, AuditTrail.Action.RECORD_ATTENDANCE,
                AuditTrail.Purpose.INTERVIEW_SCHEDULING, AuditTrail.Result.SUCCESS));
        if (input.status() == Attendance.Status.NOT_HELD) {
            notHeld(match, user.id(), event, input.rescheduling(), now);
        }
        return result;
    }

    /** 미진행 사실과 다음 행동만 양쪽에 전달한다. 재조율은 기존 매칭 자리를 유지한다. */
    private void notHeld(MatchCase match, UUID actor, UUID event, boolean reschedule, Instant now) {
        endings.end(match, actor, reschedule ? End.SCHEDULE_CHANGED : End.MATCH_CLOSED, now);
        var kind = reschedule ? InterviewNotice.INTERVIEW_RESCHEDULED : InterviewNotice.INTERVIEW_NOT_HELD;
        if (!reschedule || !actor.equals(match.owner())) {
            notifications.interview(match.id(), event, match.owner(), kind, now);
        }
        notifications.interview(match.id(), event, match.instructor(), kind, now);
        if (!reschedule) events.publishEvent(new Vacancy(match.jobId()));
    }
}
