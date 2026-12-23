package baton.batonback.matching.application.command;

import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Event;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import baton.batonback.platform.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 일정의 결정과 진행 이력, 상대방에게 보낼 서비스 알림을 함께 저장한다. */
@Service
@RequiredArgsConstructor
@Transactional
public class InterviewDecisions {

    private final InterviewLock lock;
    private final InterviewSchedules schedules;
    private final MatchNotifications notifications;
    private final Clock clock;

    /** 로그인한 회원에게 필요한 현재 일정만 반환한다. */
    public record Result(UUID id, int scheduleVersion, String state, UUID selectedSlotId) {

        /** 시작된 미확정 선택은 응답에 유효한 후보로 표시하지 않는다. */
        static Result of(UUID id, InterviewSchedule schedule, Instant now) {
            return new Result(id, schedule.version(), schedule.state(), schedule.effectiveSelection(now));
        }
    }

    /** 선택 후보에 대한 강사의 확인을 한 번만 기록한다. */
    public Result select(CurrentUser user, UUID id, int version, UUID slot) {
        user.require("INSTRUCTOR");
        var locked = lock.acquire(user, id);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var next = locked.current().select(locked.schedule(), version, slot, now);
        if (!next.equals(locked.schedule())) {
            var event = schedules.update(id, next, user.id(), Event.SLOT_SELECTED, now);
            notifications.interview(id, event, locked.current().match().owner(), InterviewNotice.SLOT_SELECTED, now);
        }
        return Result.of(id, next, now);
    }

    /** 양측이 같은 시간을 확인한 시점에 확정 사실을 알린다. 개인정보 공개는 별도 절차다. */
    public Result confirm(CurrentUser user, UUID id, int version, UUID slot) {
        user.require("OWNER");
        var locked = lock.acquire(user, id);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var next = locked.current().confirm(locked.schedule(), version, slot, now);
        if (!next.equals(locked.schedule())) {
            var event = schedules.update(id, next, user.id(), Event.INTERVIEW_CONFIRMED, now);
            var match = locked.current().match();
            notifications.interview(id, event, match.instructor(), InterviewNotice.INTERVIEW_CONFIRMED, now);
            notifications.interview(id, event, match.owner(), InterviewNotice.INTERVIEW_CONFIRMED, now);
        }
        return Result.of(id, next, now);
    }

    /** 다른 일정 요청 직후의 재전송이 새 후보를 지우거나 회차를 또 올리지 않게 한다. */
    public Result requestOthers(CurrentUser user, UUID id, int version) {
        user.require("INSTRUCTOR");
        var locked = lock.acquire(user, id);
        var schedule = locked.schedule();
        locked.current().requireMatched();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (schedule.version() == version + 1 && schedule.slots().isEmpty()
                && schedules.recorded(id, schedule.version(), user.id(), Event.OTHER_SLOTS_REQUESTED)) {
            return Result.of(id, schedule, now);
        }
        var next = locked.current().requestOthers(schedule, version, now);
        var event = schedules.update(id, next, user.id(), Event.OTHER_SLOTS_REQUESTED, now);
        notifications.interview(id, event, locked.current().match().owner(), InterviewNotice.OTHER_SLOTS_REQUESTED, now);
        return Result.of(id, next, now);
    }
}
