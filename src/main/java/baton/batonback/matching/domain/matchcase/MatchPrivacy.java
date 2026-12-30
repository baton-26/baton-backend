package baton.batonback.matching.domain.matchcase;

import java.time.Duration;
import java.time.Instant;

/** 기한에 도달한 순간부터 접근을 막는다. 저장소 정리 작업이 늦어져도 유예하지 않는다. */
public final class MatchPrivacy {

    public static final Duration CONTACT = Duration.ofDays(7);
    public static final Duration CONDITIONS = Duration.ofDays(30);
    public static final Duration REPORT = Duration.ofDays(90);

    /** 기한 계산 외의 상태를 가지지 않는다. */
    private MatchPrivacy() {}

    /** 자동 확정 처리 전이라도 원래 기한을 기준으로 판단한다. */
    public static boolean contactExpired(Hiring hiring, Instant now) {
        var confirmed = hiring.due(now) ? hiring.dueAt() : hiring.confirmedAt();
        return confirmed != null && !now.isBefore(confirmed.plus(CONTACT));
    }

    /** 신고 직전에 조건을 복사해도 되는지 확인한다. 진행 중인 회차에는 종료 기한이 없다. */
    public static boolean keepConditions(Instant end, Instant now) {
        return end == null || now.isBefore(end.plus(CONDITIONS));
    }
}
