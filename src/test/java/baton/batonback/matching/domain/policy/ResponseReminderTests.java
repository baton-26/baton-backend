package baton.batonback.matching.domain.policy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 사전 안내와 한국 시각 이메일 발송 구간의 경계를 고정 시각으로 확인한다. */
class ResponseReminderTests {

    /** 하루 전 정각은 포함하고 만료 정각 및 처음부터 하루 이하인 회차는 제외한다. */
    @Test
    void onlyLongRoundsInLastDay() {
        var end = Instant.parse("2026-12-24T04:00:00Z");
        var start = end.minusSeconds(86400);
        var sent = start.minusSeconds(1);
        assertThat(ResponseWindow.reminderDue(sent, end, start.minusNanos(1))).isFalse();
        assertThat(ResponseWindow.reminderDue(sent, end, start)).isTrue();
        assertThat(ResponseWindow.reminderDue(sent, end, end.minusNanos(1))).isTrue();
        assertThat(ResponseWindow.reminderDue(sent, end, end)).isFalse();
        assertThat(ResponseWindow.reminderDue(start, end, start.plusSeconds(1))).isFalse();
        assertThat(ResponseWindow.reminderDue(start.plusSeconds(1), end, end.minusSeconds(1))).isFalse();
    }

    /** 오전 9시로 유예한 발송이 기한과 겹치면 이메일은 예약하지 않는다. */
    @Test
    void nextDeliveryMustPrecedeExpiry() {
        var night = Instant.parse("2026-12-23T12:00:00Z");
        var morning = Instant.parse("2026-12-24T00:00:00Z");
        assertThat(ResponseWindow.reminderEmailAt(night.minusSeconds(1), morning)).isEqualTo(night.minusSeconds(1));
        assertThat(ResponseWindow.reminderEmailAt(night, morning)).isNull();
        assertThat(ResponseWindow.reminderEmailAt(night, morning.plusSeconds(1))).isEqualTo(morning);
        assertThat(ResponseWindow.reminderEmailAt(morning, morning.plusSeconds(1))).isEqualTo(morning);
    }
}
