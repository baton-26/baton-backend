package baton.batonback.safety.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 신고에서 비롯된 경고 또는 개별 정지 이력이다. */
public record Sanction(UUID id, UUID member, UUID report, UUID operator, Kind kind, String grounds,
        Instant start, Instant end, Instant revokedAt, UUID revokedBy, String revokeReason) {

    /** 경고만으로는 이용을 중단하지 않는다. */
    public enum Kind { WARNING, SUSPENSION }

    /** 신고 횟수와 관계없이 담당자가 결정한 조치만 생성한다. */
    public static Sanction from(Review review, UUID member) {
        var action = review.decision().action();
        if (!action.sanction()) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        var kind = action == Review.Action.WARNING ? Kind.WARNING : Kind.SUSPENSION;
        return new Sanction(UUID.randomUUID(), member, review.report().id(), review.handler(), kind,
                review.decision().resolution(), review.resolvedAt(), action.expires(review.resolvedAt()), null, null, null);
    }

    /** 이미 끝난 정지나 경고는 해제할 수 없고 최초 처분 자체는 그대로 보관한다. */
    public Sanction revoke(UUID actor, String reason, Instant now) {
        if (kind != Kind.SUSPENSION || revokedAt != null || now.isBefore(start)
                || end != null && !now.isBefore(end)) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        return new Sanction(id, member, report, operator, kind, grounds, start, end, now, actor, Review.required(reason));
    }
}
