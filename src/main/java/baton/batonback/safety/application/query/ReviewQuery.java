package baton.batonback.safety.application.query;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.ReportHistory;
import baton.batonback.safety.domain.AbuseReport;
import baton.batonback.safety.domain.Review;
import baton.batonback.safety.domain.Reviews;
import baton.batonback.safety.domain.Sanction;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 신고자와 운영자의 응답 자료형을 분리해 내부 기록이 섞이는 것을 방지한다. */
@Service
@RequiredArgsConstructor
public class ReviewQuery {

    private final Reviews reviews;
    private final ReportHistory history;
    private final AuditTrail audit;
    private final JsonMapper json;
    private final Clock clock;

    /** 신고자가 자신의 접수 번호로 볼 수 있는 정보다. */
    public record Reply(String reportNo, Review.Status status, String reporterReply) {}

    /** 계정 ID가 없어도 운영자는 개별 제재의 해제 여부를 확인할 수 있다. */
    public record Measure(Sanction.Kind kind, Instant start, Instant end, Instant revokedAt, UUID revokedBy,
            String revokeReason) {}

    /** 원문은 상세에서만 제공하고 인증 정보나 양쪽의 연락처는 조회하지 않는다. */
    public record Detail(UUID id, UUID caseId, String reportNo, Review.Status status, long version, UUID handler, Instant createdAt,
            AbuseReport.Category category, AbuseReport.Type reportType, String reason, JsonNode reportedSnapshot,
            List<ReportHistory.Entry> history, Review.Decision decision, Instant resolvedAt, Measure measure) {}

    /** 상대방이 번호를 알아내더라도 답변이나 신고 여부는 공개하지 않는다. */
    @Transactional(readOnly = true)
    public Reply reply(CurrentUser user, String number) {
        if (!number.startsWith("RPT-")) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var review = reviews.own(user.id(), number.substring(4));
        var decision = visibleDecision(review, Review.contentExpired(review.resolvedAt(), clock.instant()));
        return new Reply(number, review.status(), decision == null ? null : decision.reporterReply());
    }

    /** 조회만으로 처리자를 배정하지 않는다. */
    @Transactional(readOnly = true)
    public Slice<Reviews.Summary> list(CurrentUser user, Review.Status status, UUID cursor, int size) {
        user.require("OPERATOR");
        return Slice.from(reviews.list(status, cursor, Slice.limit(size)), size, Reviews.Summary::id);
    }

    /** 같은 시점의 신고, 진행 이력과 조치를 조합하고 민감 정보 접근을 기록한다. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Detail detail(CurrentUser user, UUID id) {
        var actor = user.require("OPERATOR");
        var review = reviews.get(id, false);
        var report = review.report();
        var input = report.submission();
        var now = clock.instant();
        boolean expired = Review.contentExpired(review.resolvedAt(), now);
        var measure = reviews.sanction(id).map(s -> new Measure(s.kind(), s.start(), s.end(),
                s.revokedAt(), s.revokedBy(), Review.contentExpired(s.revokedAt(), now) ? "파기됨" : s.revokeReason()))
                .orElse(null);
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.ABUSE_REPORT, id, AuditTrail.Action.VIEW_PRIVATE,
                AuditTrail.Purpose.MEMBER_SAFETY, AuditTrail.Result.SUCCESS));
        return new Detail(id, input.caseId(), "RPT-" + report.number(), review.status(), review.version(), review.handler(),
                report.createdAt(), input.category(), input.type(), expired ? "파기됨" : input.reason(),
                expired ? json.createObjectNode().put("erased", true) : json.readTree(report.snapshot()),
                history.events(input.caseId()), visibleDecision(review, expired), review.resolvedAt(), measure);
    }

    /** 정리 전후에 동일한 파기 표시를 사용하고 조치 수준은 유지한다. */
    private Review.Decision visibleDecision(Review review, boolean expired) {
        var decision = review.decision();
        if (!expired || decision == null) return decision;
        return new Review.Decision(decision.action(), "파기됨", "파기됨", null);
    }
}
