package baton.batonback.safety.application.command;

import baton.batonback.account.api.AccountMeasures;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.notification.api.SafetyNotifications;
import baton.batonback.notification.api.SafetyNotifications.Notice;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.ReportHistory;
import baton.batonback.safety.domain.Review;
import baton.batonback.safety.domain.Reviews;
import baton.batonback.safety.domain.Sanction;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 신고 한 건의 결론, 계정 상태, 매칭 정리, 알림과 감사를 모두 함께 저장한다. */
@Service
@RequiredArgsConstructor
@Transactional
public class ReportReview {

    private final Reviews reviews;
    private final AccountMeasures accounts;
    private final ReportHistory history;
    private final SafetyNotifications notifications;
    private final AuditTrail audit;
    private final Clock clock;

    /** 화면을 갱신하는 데 필요한 신고 번호와 버전만 제공한다. */
    public record Result(UUID id, Review.Status status, long version) {}

    /** 미처리 신고를 현재 운영자가 맡는다. */
    public Result start(CurrentUser user, UUID id, long version) {
        var operator = user.require("OPERATOR");
        var next = reviews.get(id, true).start(operator, version);
        return save(next, AuditTrail.Action.START_REVIEW);
    }

    /** 신고 상대를 재확인하고 동일 계정의 제재 결정과 해제를 순서대로 처리한다. */
    public Result resolve(CurrentUser user, UUID id, long version, Review.Decision decision) {
        var operator = user.require("OPERATOR");
        var current = reviews.get(id, true);
        var report = current.report();
        var member = history.subject(report.submission().caseId(), report.reporter(),
                report.targetJob(), report.targetAccount());
        boolean available = accounts.lock(member);
        var next = current.decide(operator, version, decision, now());
        var result = save(next, AuditTrail.Action.RESOLVE_REPORT);
        if (available) apply(next, member);
        notifications.resolved(report.reporter(), id, next.resolvedAt());
        return result;
    }

    /** 경고에는 정지 효과가 없다. 주의 안내는 신고 기록과 안내만 남긴다. */
    private void apply(Review review, UUID member) {
        var action = review.decision().action();
        if (action == Review.Action.NONE) return;
        if (action == Review.Action.NOTICE) {
            notifications.notifyMember(member, Notice.ACCOUNT_NOTICE, UUID.randomUUID(), review.resolvedAt());
            return;
        }
        var sanction = Sanction.from(review, member);
        reviews.impose(sanction);
        boolean suspension = sanction.kind() == Sanction.Kind.SUSPENSION;
        if (suspension) accounts.suspend(member, review.handler());
        notifications.notifyMember(member, suspension ? Notice.ACCOUNT_SUSPENDED : Notice.ACCOUNT_WARNING,
                sanction.id(), sanction.start());
    }

    /** 해제 사유와 처리자를 보존한다. 별개인 다른 정지까지 한꺼번에 해제하지 않는다. */
    public void revoke(CurrentUser user, UUID reportId, String reason) {
        var actor = user.require("OPERATOR");
        reviews.get(reportId, true);
        var sanction = reviews.sanction(reportId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));
        var member = sanction.member();
        boolean available = accounts.lock(member);
        var released = sanction.revoke(actor, reason, now());
        reviews.release(released);
        accounts.resumeIfEligible(member);
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.ACCOUNT_SANCTION, sanction.id(),
                AuditTrail.Action.REVOKE_SUSPENSION, AuditTrail.Purpose.MEMBER_SAFETY, AuditTrail.Result.SUCCESS));
        if (available) notifications.notifyMember(member, Notice.SUSPENSION_REVOKED, sanction.id(), released.revokedAt());
    }

    /** 운영자 처리 기록에 내부 메모를 복제하지 않는다. */
    private Result save(Review review, AuditTrail.Action action) {
        reviews.update(review);
        var id = review.report().id();
        audit.record(new AuditTrail.Event(review.handler(), AuditTrail.Target.ABUSE_REPORT, id, action,
                AuditTrail.Purpose.MEMBER_SAFETY, AuditTrail.Result.SUCCESS));
        return new Result(id, review.status(), review.version());
    }

    /** DB 저장과 비교에 쓰는 정밀도를 일치시킨다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
