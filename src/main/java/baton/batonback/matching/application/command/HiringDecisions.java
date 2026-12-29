package baton.batonback.matching.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.application.query.HiringResult;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.matching.domain.matchcase.Hiring.Answer;
import baton.batonback.matching.domain.matchcase.Hiring.Event;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.Hiring.Resolution;
import baton.batonback.matching.domain.matchcase.HiringRecords;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 기한이 지난 경우 요청과 정기 점검이 같은 매칭 잠금과 자동 확정 경로를 사용한다. */
@Service
@RequiredArgsConstructor
public class HiringDecisions {

    private final InterviewViews views;
    private final OutcomeLock lock;
    private final HiringReview review;
    private final HiringRecords records;
    private final DisclosureEndings endings;
    private final MatchNotifications notifications;
    private final AuditTrail audit;
    private final Clock clock;

    /** 기한을 넘긴 이의 요청에만 자동 확정을 먼저 커밋하고 충돌 응답을 반환한다. */
    private static final class LateDispute extends BusinessException {

        /** 이미 채용으로 확정되었으므로 화면에서 최신 결과를 조회하도록 한다. */
        private LateDispute() {
            super(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 강사 응답은 잠금을 얻은 뒤의 현재 시각으로 기한을 판단한다. */
    @Transactional(noRollbackFor = LateDispute.class)
    public HiringResult respond(CurrentUser user, UUID id, Answer answer) {
        var instructor = user.require("INSTRUCTOR");
        var parties = views.parties(id).filter(p -> instructor.equals(p.instructor()))
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var locked = lock.acquire(parties);
        var current = locked.current();
        var hiring = current.hiring();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (alreadyAnswered(current, answer)) return HiringResult.of(current, hiring, now);
        requireOpen(locked);
        if (hiring.due(now)) {
            var result = autoConfirm(locked, now);
            if (answer == Answer.DISPUTE) throw new LateDispute();
            return result;
        }
        var next = hiring.respond(answer, now);
        var type = answer == Answer.CONFIRM ? Event.HIRING_CONFIRMED : Event.HIRING_DISPUTED;
        return save(current, instructor, type, next, null, now);
    }

    /** 이전과 동일한 강사 응답은 이력과 알림을 반복하지 않는다. */
    private boolean alreadyAnswered(MatchCase.Current current, Answer answer) {
        var hiring = current.hiring();
        if (answer == Answer.DISPUTE) {
            return current.matched() && hiring.outcome() == Outcome.UNDER_REVIEW
                    && hiring.disputedAt() != null && hiring.reviewedAt() == null;
        }
        return answer == Answer.CONFIRM && "HIRED".equals(current.closeReason())
                && hiring.outcome() == Outcome.HIRED && hiring.confirmedAt() != null && hiring.disputedAt() == null;
    }

    /** 기한 점검이나 늦은 응답이 이미 잠근 건에만 적용한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public HiringResult autoConfirm(OutcomeLock.Locked locked, Instant now) {
        requireOpen(locked);
        var current = locked.current();
        var checked = review.route(current.match(), current.hiring(), now);
        if (checked.outcome() == Outcome.UNDER_REVIEW) return HiringResult.of(current, checked, now);
        return save(current, null, Event.HIRING_AUTO_CONFIRMED, current.hiring().expire(now), null, now);
    }

    /** 목록을 연 시점과 무관하게 최종 제출 시 미처리 여부와 처리자 권한을 다시 확인한다. */
    @Transactional
    public HiringResult resolve(CurrentUser user, UUID id, Resolution resolution) {
        var actor = user.require("OPERATOR");
        var locked = lock.acquire(lock.reporter(user, id));
        var current = locked.current();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (current.hiring().reviewedAt() != null && records.resolved(id, actor, resolution)) {
            return HiringResult.of(current, current.hiring(), now);
        }
        requireOpen(locked);
        var next = current.hiring().resolve(resolution, now);
        return save(current, actor, Event.HIRING_DISPUTE_RESOLVED, next, resolution.grounds(), now);
    }

    /** 과거에 진행했던 다른 회차나 이미 종료한 매칭에는 새로운 결정을 저장할 수 없다. */
    private void requireOpen(OutcomeLock.Locked locked) {
        locked.current().requireMatched();
        if (!locked.schedule().held()) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
    }

    /** 이의가 들어온 시점에 즉시 공개를 끝내고 이후 결정으로 종료한 동의나 모집을 복구하지 않는다. */
    private HiringResult save(MatchCase.Current current, UUID actor, Event type, Hiring next, String grounds, Instant now) {
        var match = current.match();
        var id = match.id();
        var event = records.decide(id, actor, type, next, grounds, now);
        if (type == Event.HIRING_DISPUTED) endings.end(match, actor, End.HIRING_DISPUTED, now);
        var action = switch (type) {
            case HIRING_DISPUTED -> AuditTrail.Action.DISPUTE_HIRING;
            case HIRING_DISPUTE_RESOLVED -> AuditTrail.Action.RESOLVE_HIRING;
            case HIRING_CONFIRMED, HIRING_AUTO_CONFIRMED -> AuditTrail.Action.CONFIRM_HIRING;
        };
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.INTERVIEW, id, action,
                AuditTrail.Purpose.HIRING, AuditTrail.Result.SUCCESS));
        var notice = switch (type) {
            case HIRING_DISPUTED -> InterviewNotice.HIRING_DISPUTED;
            case HIRING_DISPUTE_RESOLVED -> next.disputedAt() == null
                    ? InterviewNotice.HIRING_REVIEW_RESOLVED : InterviewNotice.HIRING_DISPUTE_RESOLVED;
            case HIRING_CONFIRMED, HIRING_AUTO_CONFIRMED -> InterviewNotice.HIRING_CONFIRMED;
        };
        notifications.interview(id, event, match.owner(), notice, now);
        if (type == Event.HIRING_DISPUTE_RESOLVED || type == Event.HIRING_AUTO_CONFIRMED) {
            notifications.interview(id, event, match.instructor(), notice, now);
        }
        return HiringResult.of(current, next, now);
    }
}
