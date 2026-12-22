package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.matchcase.MatchCase.Action;
import baton.batonback.matching.domain.matchcase.MatchCase.Current;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.matching.domain.matchcase.MatchCase.State;
import baton.batonback.shared.BusinessException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 두 당사자가 같은 마감 시각과 철회 기준을 사용하는지 DB 없이 검증한다. */
class ResponseRoundTests {

    private final Instant deadline = Instant.parse("2026-12-21T00:00:00Z");
    private final UUID round = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID teacher = UUID.randomUUID();

    /** 같은 매칭에서 기한과 직전 선택만 바꿔 본다. */
    private Current current(Intent left, Intent right) {
        var sent = deadline.minusSeconds(86400);
        var match = new MatchCase(UUID.randomUUID(), UUID.randomUUID(), owner, teacher, 123456,
                State.RESPONDING, 1, sent);
        return new Current(match, round, sent, deadline, left, right, null,
                new Hiring(null, null, null, null, null, null, null), false, null);
    }

    /** 기한에 도달하면 마지막 희망이 들어오더라도 원래 기한으로 종료한다. */
    @Test
    void boundaryIsExclusiveForBothParticipants() {
        var open = current(Intent.WANT, null);
        assertThat(open.respond(round, teacher, Intent.WANT, deadline.minusNanos(1)).action()).isEqualTo(Action.MATCHED);
        for (var now : new Instant[]{deadline, deadline.plusSeconds(600)}) {
            var expired = open.respond(round, teacher, Intent.WANT, now);
            assertThat(expired.action()).isEqualTo(Action.EXPIRED);
            assertThat(expired.at()).isEqualTo(deadline);
            assertThat(expired.actor()).isNull();
            assertThat(open.respond(round, owner, Intent.DECLINE, now)).isEqualTo(expired);
        }
    }

    /** 희망 재전송, 희망 철회, 상대와 무관한 첫 거절을 구분한다. */
    @Test
    void withdrawOnlyBeforeMatching() {
        var now = deadline.minusSeconds(1);
        var open = current(null, Intent.WANT);
        assertThat(open.respond(round, teacher, Intent.WANT, now).action()).isEqualTo(Action.REPLAY);
        assertThat(open.respond(round, teacher, Intent.DECLINE, now).action()).isEqualTo(Action.DECLINED);
        assertThat(open.respond(round, owner, Intent.DECLINE, now).action()).isEqualTo(Action.DECLINED);
        assertThatThrownBy(() -> open.respond(UUID.randomUUID(), teacher, Intent.WANT, now))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> open.respond(round, UUID.randomUUID(), Intent.WANT, now))
                .isInstanceOf(BusinessException.class);
    }
}
