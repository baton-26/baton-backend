package baton.batonback.matching.domain;

import baton.batonback.matching.domain.policy.ConditionImpact;
import baton.batonback.matching.domain.policy.ConditionImpact.Action;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 야간에 조건이 달라져도 응답 기한의 기준은 변경 시각이다. */
class ConditionImpactTests {

    /** 재응답은 모집 마감까지 가능하며 정각부터는 새 회차를 만들지 않는다. */
    @Test
    void limitsTheNextWindow() {
        var now = Instant.parse("2026-12-01T16:00:00Z");
        var period = Duration.ofHours(48);
        var close = now.plusSeconds(1);
        assertThat(ConditionImpact.response(true, now, close, period).expiresAt()).isEqualTo(close);
        assertThat(ConditionImpact.response(true, now, close.plus(period), period).expiresAt()).isEqualTo(now.plus(period));
        assertThat(ConditionImpact.response(true, close, close, period).action()).isEqualTo(Action.EXPIRE);
        assertThat(ConditionImpact.response(false, now, close, period).action()).isEqualTo(Action.END);
    }
}
