package baton.batonback.matching.domain.policy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

/** 새 추천은 즉시 보여 주고, 야간에는 다음 발송 가능 시각부터 응답 기간을 계산한다. */
public record ResponseWindow(Instant sentAt, Instant emailAt, Instant expiresAt) {

    /** 사전 안내는 기한까지 하루 이하가 남았을 때 한 번만 한다. */
    public static final Duration REMINDER_LEAD = Duration.ofDays(1);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 외부 발송 시각 전에 모집이 마감되면 서비스 안에서만 추천을 확인할 수 있다. */
    public static ResponseWindow start(Instant now, Instant closesAt, Duration duration) {
        if (!now.isBefore(closesAt) || !duration.isPositive()) {
            throw new IllegalArgumentException("추천 응답 기간을 확인해 주세요.");
        }
        var eligible = nextEmailTime(now);
        var deadline = eligible.plus(duration);
        return new ResponseWindow(now, eligible.isBefore(closesAt) ? eligible : null,
                deadline.isAfter(closesAt) ? closesAt : deadline);
    }

    /** 처음부터 하루 이하인 회차는 도착 안내와 기한 안내가 겹치므로 생략한다. */
    public static boolean reminderDue(Instant sentAt, Instant expiresAt, Instant now) {
        var startsAt = expiresAt.minus(REMINDER_LEAD);
        return sentAt.isBefore(startsAt) && !now.isBefore(startsAt) && now.isBefore(expiresAt);
    }

    /** 다음 아침에 이미 끝날 회차는 서비스 안에서만 안내한다. */
    public static Instant reminderEmailAt(Instant now, Instant expiresAt) {
        var eligible = nextEmailTime(now);
        return eligible.isBefore(expiresAt) ? eligible : null;
    }

    /** 추천과 재안내 모두 한국 시각 09시부터 21시 직전까지만 발송한다. */
    private static Instant nextEmailTime(Instant now) {
        var local = now.atZone(SEOUL);
        var morning = local.with(LocalTime.of(9, 0));
        if (local.getHour() < 9) return morning.toInstant();
        if (local.getHour() >= 21) return morning.plusDays(1).toInstant();
        return now;
    }
}
