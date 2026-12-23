package baton.batonback.matching.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.application.command.ConditionPlan.Item;
import baton.batonback.matching.application.query.Candidate;
import baton.batonback.matching.application.query.ConditionNotice;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import baton.batonback.matching.domain.matchcase.MatchCase.Side;
import baton.batonback.matching.domain.policy.ConditionImpact.Action;
import baton.batonback.matching.domain.policy.ConditionMatch.Reason;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import baton.batonback.notification.api.MatchNotifications;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 이미 양측이 희망한 면접은 별도 재응답 없이 유지하거나 취소한다. */
@Component
@RequiredArgsConstructor
class InterviewConditions {

    private final InterviewConditionHistory history;
    private final DisclosureEndings endings;
    private final MatchNotifications notifications;
    private final AuditTrail audit;

    /** 면접 유지 시에는 기존 일정과 유효한 동의를 변경하지 않는다. */
    void apply(Item item, Side side, Instant now) {
        var current = item.current();
        var match = current.match();
        var actor = side == Side.OWNER ? match.owner() : match.instructor();
        var peer = side == Side.OWNER ? match.instructor() : match.owner();
        var schedule = item.schedule();
        var notice = ConditionNotice.of(side.name(), conditions(item.before()), conditions(item.after()),
                acceptsRegion(item.before()), acceptsRegion(item.after()));
        if (item.impact().action() == Action.KEEP) {
            var event = history.record(match.id(), current.roundId(), actor, schedule, notice, now);
            notifications.interview(match.id(), event, peer, InterviewNotice.CONDITION_CHANGE_NOTICE, now);
            return;
        }

        // 직접 취소와 같은 시각·일정 검사를 거친다. 성사된 추천 회차는 덮어쓰지 않는다.
        var seen = new Seen(schedule.version(), schedule.state(), schedule.effectiveSelection(now));
        var cancelled = current.cancel(schedule, seen, now);
        var event = history.record(match.id(), current.roundId(), actor, cancelled, notice, now);
        endings.end(match, actor, End.MATCH_CLOSED, now);
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.INTERVIEW, match.id(), AuditTrail.Action.CANCEL,
                AuditTrail.Purpose.INTERVIEW_SCHEDULING, AuditTrail.Result.SUCCESS));
        for (var recipient : List.of(actor, peer)) {
            notifications.interview(match.id(), event, recipient, InterviewNotice.INTERVIEW_CONDITION_CANCELLED, now);
        }
    }

    /** 면접은 신규 추천이 불가능해도 유지될 수 있으므로 추천 순위를 계산하지 않는다. */
    private AnonymousSnapshot conditions(Candidate candidate) {
        return new AnonymousSnapshot(RankedCandidate.offer(candidate.job()),
                RankedCandidate.preference(candidate.instructor()), List.of());
    }

    /** 강사의 희망 지역 목록은 이력에 복사하지 않는다. */
    private boolean acceptsRegion(Candidate candidate) {
        return candidate.comparison().differences().stream().noneMatch(difference -> difference.reason() == Reason.REGION);
    }
}
