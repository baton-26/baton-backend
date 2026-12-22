package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.matchcase.Hiring.Answer;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.shared.BusinessException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 기한 정각부터는 사용자 응답을 받지 않고 같은 시각으로 자동 확정한다. */
class HiringBoundaryTests {

    private final Instant due = Instant.parse("2026-12-24T05:30:00Z");
    private final Hiring pending = new Hiring(Outcome.HIRED, UUID.randomUUID(), due.minusSeconds(172800),
            due, null, null, null);

    /** 마감 직전 이의가 접수되면 기한을 지나도 확정하지 않는다. */
    @Test
    void disputeWinsBeforeDeadline() {
        var before = due.minusNanos(1);
        assertThat(pending.due(before)).isFalse();
        assertThat(pending.respond(Answer.CONFIRM, before).confirmedAt()).isEqualTo(before);
        var disputed = pending.respond(Answer.DISPUTE, before);
        assertThat(disputed.disputedAt()).isEqualTo(before);
        assertThat(disputed.due(due.plusSeconds(3600))).isFalse();
        assertThatThrownBy(() -> disputed.expire(due)).isInstanceOf(BusinessException.class);
    }

    /** 작업이 밀려도 자동 확정은 원래 기한 기준이다. */
    @Test
    void atAndAfterDeadlineUseSameInstant() {
        for (var now : new Instant[]{due, due.plusSeconds(600)}) {
            assertThat(pending.due(now)).isTrue();
            assertThat(pending.expire(now).confirmedAt()).isEqualTo(due);
            assertThatThrownBy(() -> pending.respond(Answer.DISPUTE, now)).isInstanceOf(BusinessException.class);
        }
    }
}
