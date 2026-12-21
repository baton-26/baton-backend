package baton.batonback.matching.domain.policy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 네트워크나 시스템 시간대에 기대지 않고 한국 시간의 두 경계를 검사한다. */
class ResponseWindowTests {

    private static final Duration PERIOD = Duration.ofHours(48);
    private static final Instant MORNING = Instant.parse("2026-12-21T00:00:00Z");
    private static final Instant NIGHT = MORNING.plus(Duration.ofHours(12));

    /** 09시부터 21시 전까지는 바로 발송할 수 있다. */
    @Test
    void dayWindowIncludesNineAndExcludesTwentyOne() {
        var end = MORNING.plus(Duration.ofDays(5));
        for (Instant sent : new Instant[]{MORNING, NIGHT.minusSeconds(1)}) {
            var window = ResponseWindow.start(sent, end, PERIOD);
            assertThat(window.emailAt()).isEqualTo(sent);
            assertThat(window.expiresAt()).isEqualTo(sent.plus(PERIOD));
        }
        assertThat(ResponseWindow.start(MORNING.minusSeconds(1), end, PERIOD).emailAt()).isEqualTo(MORNING);
        var night = ResponseWindow.start(NIGHT, end, PERIOD);
        assertThat(night.sentAt()).isEqualTo(NIGHT);
        assertThat(night.emailAt()).isEqualTo(MORNING.plus(Duration.ofDays(1)));
        assertThat(night.expiresAt()).isEqualTo(MORNING.plus(Duration.ofDays(3)));
    }

    /** 발송 예정 시각에 이미 마감이면 메일 대기를 남기지 않는다. */
    @Test
    void limitsBothDeadlinesToActualClosing() {
        var early = ResponseWindow.start(NIGHT, MORNING.plus(Duration.ofDays(1)), PERIOD);
        assertThat(early.emailAt()).isNull();
        assertThat(early.expiresAt()).isEqualTo(MORNING.plus(Duration.ofDays(1)));
        assertThat(ResponseWindow.start(MORNING, NIGHT, PERIOD).expiresAt()).isEqualTo(NIGHT);
    }
}
