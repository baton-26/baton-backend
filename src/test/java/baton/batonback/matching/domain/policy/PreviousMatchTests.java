package baton.batonback.matching.domain.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 마감 작업 지연과 무관하게 실제 종료 시각에서 대기 기간을 계산한다. */
class PreviousMatchTests {

    private static final Instant CLOSED = Instant.parse("2026-12-01T00:00:00Z");
    private static final Duration WAIT = Duration.ofDays(14);

    /** 종료 순간의 조건은 대기를 면제하지 않고 14일 경계부터 허용한다. */
    @Test
    void delayBoundaryAndChange() {
        var prior = new PreviousMatch(UUID.randomUUID(), "NOT_MATCHED", CLOSED);
        var end = CLOSED.plus(WAIT);
        assertThat(prior.permits(CLOSED, null, end.minusNanos(1), WAIT)).isFalse();
        assertThat(prior.permits(null, null, end, WAIT)).isTrue();
        assertThat(prior.permits(null, CLOSED.plusSeconds(1), end.minusSeconds(1), WAIT)).isTrue();
        assertThat(prior.permits(CLOSED.plusSeconds(1), null, end.minusSeconds(1), WAIT)).isTrue();
    }

    /** 종료 사유마다 대기와 조건 변경을 다르게 적용한다. */
    @Test
    void cannotReopenActiveOrFinalCases() {
        var later = CLOSED.plus(Duration.ofDays(30));
        var id = UUID.randomUUID();
        assertThat(new PreviousMatch(id, null, null).permits(later, later, later, WAIT)).isFalse();
        for (String reason : new String[]{"HIRED", "NOT_HIRED"}) {
            assertThat(new PreviousMatch(id, reason, CLOSED).permits(later, null, later, WAIT)).isFalse();
        }
        for (String reason : new String[]{"INTERVIEW_CANCELLED", "INTERVIEW_NOT_HELD"}) {
            var prior = new PreviousMatch(id, reason, CLOSED);
            assertThat(prior.permits(null, null, later, WAIT)).isFalse();
            assertThat(prior.permits(later, null, later, WAIT)).isTrue();
        }
    }
}
