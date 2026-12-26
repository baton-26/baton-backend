package baton.batonback.notification.domain.delivery;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 정책만 바꾸어 추가 시도 횟수와 간격을 조정할 수 있는지 검증한다. */
class EmailRetryPolicyTests {

    /** 실패한 시각마다 그 회차의 간격만 더한다. 빈 목록은 최초 발송만 허용한다. */
    @Test
    void usesConfiguredScheduleAndStopsAtItsEnd() {
        var policy = new EmailRetryPolicy(List.of(Duration.ofSeconds(10), Duration.ofMinutes(2)));
        var at = Instant.parse("2026-12-27T00:00:00Z");
        assertThat(policy.next(1, at)).contains(at.plusSeconds(10));
        assertThat(policy.next(2, at)).contains(at.plusSeconds(120));
        assertThat(policy.next(3, at)).isEmpty();
        assertThat(new EmailRetryPolicy(List.of()).next(1, at)).isEmpty();
    }

    /** 0초 또는 음수 간격으로 즉시 재발송하는 설정은 거부한다. */
    @Test
    void rejectsInvalidDelays() {
        assertThatThrownBy(() -> new EmailRetryPolicy(List.of(Duration.ZERO)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EmailRetryPolicy(List.of(Duration.ofSeconds(-1))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
