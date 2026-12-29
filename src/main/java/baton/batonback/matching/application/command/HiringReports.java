package baton.batonback.matching.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.job.api.HiringJobs;
import baton.batonback.matching.application.query.HiringResult;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.HiringRecords;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import baton.batonback.platform.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 원장 또는 대리 운영자의 결과 보고를 저장한다. 채용의 최종 확정은 별도 절차다. */
@Service
@RequiredArgsConstructor
public class HiringReports {

    private final HiringReview review;
    private final OutcomeLock lock;
    private final HiringJobs jobs;
    private final HiringRecords records;
    private final DisclosureEndings endings;
    private final MatchNotifications notifications;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Value("${baton.matching.hiring-confirm-period:P2D}")
    private Duration period;

    /** 원장만 모집을 종료할 수 있다. 같은 채용 보고를 다시 보내도 이전 기한을 유지한다. */
    @Transactional
    public HiringResult report(CurrentUser user, UUID id, Hiring.Report input) {
        var parties = lock.reporter(user, id);
        if (input.closeJob()) {
            user.require("OWNER");
            jobs.lockForClosing(user, parties.job());
        }
        var locked = lock.acquire(parties);
        var current = locked.current();
        var match = current.match();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if ((current.hiringOutcome() == input.outcome() || current.hiringOutcome() == Outcome.UNDER_REVIEW
                && current.hiring().disputedAt() == null) && current.hiring().reviewedAt() == null
                && records.repeated(id, user.id(), input)) {
            return result(user, current, current.hiring(), now);
        }
        if (period.isNegative() || period.isZero()) throw new IllegalStateException("확인 기한을 설정해야 합니다.");
        var next = current.report(locked.schedule(), input, user.id(), now, period);
        var event = records.report(current, input, next);
        // 중복 검사 뒤에만 원장이 본 버전을 대조한다. 최초 요청의 모집 종료와 보고는 함께 롤백된다.
        if (input.closeJob()) jobs.close(user, match.jobId(), input.jobVersion());
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.INTERVIEW, id, AuditTrail.Action.REPORT_HIRING,
                AuditTrail.Purpose.HIRING, AuditTrail.Result.SUCCESS));
        next = review.route(match, next, now);
        if (next.outcome() == Outcome.HIRED) {
            notifications.interview(id, event, match.instructor(), InterviewNotice.HIRING_CONFIRM_REQUEST, now);
        } else if (next.outcome() == Outcome.NOT_HIRED) {
            endings.end(match, user.id(), End.MATCH_CLOSED, now);
            notifications.interview(id, event, match.instructor(), InterviewNotice.NOT_HIRED, now);
        }
        if (current.hiringOutcome() == null && !input.closeJob()) events.publishEvent(new Vacancy(match.jobId()));
        return result(user, current, next, now);
    }

    /** 최초 보고와 재전송 모두 소유권을 확인한 매칭의 공고만 원장에게 돌려준다. */
    private HiringResult result(CurrentUser user, MatchCase.Current current, Hiring hiring, Instant now) {
        var summary = HiringResult.of(current, hiring, now);
        return "OWNER".equals(user.role()) ? new HiringResult.Owner(summary, current.match().jobId()) : summary;
    }
}
