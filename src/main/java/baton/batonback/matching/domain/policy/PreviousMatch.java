package baton.batonback.matching.domain.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** 한 공고에서 이전 매칭을 다시 열 수 있는지 판정한다. 종료 시각은 실제 거절 시각 또는 무응답 기한이다. */
public record PreviousMatch(UUID instructor, String reason, Instant closedAt) {

    /** 대기 면제는 나머지 추천 자격이나 최종 채용 결과를 무시하지 않는다. */
    public boolean permits(Instant jobChanged, Instant instructorChanged, Instant now, Duration waiting) {
        if (closedAt == null || reason == null) return false;
        boolean changed = afterClosing(jobChanged, now) || afterClosing(instructorChanged, now);
        return switch (reason) {
            case "NOT_MATCHED" -> changed || !now.isBefore(closedAt.plus(waiting));
            case "INTERVIEW_CANCELLED", "INTERVIEW_NOT_HELD" -> changed;
            case "CONDITION_CHANGED", "RESTRICTED" -> true;
            // 채용·미채용 확정과 알 수 없는 종료 사유는 자동으로 다시 열지 않는다.
            default -> false;
        };
    }

    /** 종료와 동시에 저장된 값이나 미래 시각으로는 대기를 면제하지 않는다. */
    private boolean afterClosing(Instant changedAt, Instant now) {
        return changedAt != null && changedAt.isAfter(closedAt) && !changedAt.isAfter(now);
    }
}
