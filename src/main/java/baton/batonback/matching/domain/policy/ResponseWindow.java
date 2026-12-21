package baton.batonback.matching.domain.policy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

/** 새 추천은 즉시 보여 주고, 야간에는 다음 발송 가능 시각부터 응답 기간을 계산한다. */
public record ResponseWindow(Instant sentAt, Instant emailAt, Instant expiresAt) {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 외부 발송 시각 전에 모집이 마감되면 서비스 안에서만 추천을 확인할 수 있다. */
    public static ResponseWindow start(Instant now, Instant closesAt, Duration duration) {
        if (!now.isBefore(closesAt) || !duration.isPositive()) {
            throw new IllegalArgumentException("추천 응답 기간을 확인해 주세요.");
        }
        var local = now.atZone(SEOUL);
        var morning = local.with(LocalTime.of(9, 0));
        Instant eligible = now;
        if (local.getHour() < 9) eligible = morning.toInstant();
        if (local.getHour() >= 21) eligible = morning.plusDays(1).toInstant();
        var deadline = eligible.plus(duration);
        return new ResponseWindow(now, eligible.isBefore(closesAt) ? eligible : null,
                deadline.isAfter(closesAt) ? closesAt : deadline);
    }
}
