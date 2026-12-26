package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.notification.api.MatchMailEligibility;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** 추천 업무가 실제로 기록한 회차와 발송 직전에 다시 읽은 요청을 대조한다. */
class MatchMailEligibilityTests extends RecommendationSupport {

    @Autowired private RecommendationBatch batch;
    @Autowired private RecommendationResponses responses;
    @Autowired private MatchMailEligibility eligibility;

    /** 한국 시각 21시부터 다음 아침으로 미루고 기한 정각과 다른 회차는 제외한다. */
    @Test
    void respectsNightWindowDeadlineAndOnlyTheCurrentUnansweredRound() {
        assertThat(batch.fill(job)).isOne();
        var match = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, match);
        var night = Instant.now().atZone(ZoneId.of("Asia/Seoul")).toLocalDate()
                .atTime(21, 0).atZone(ZoneId.of("Asia/Seoul")).toInstant();
        var morning = night.plusSeconds(12 * 3600);
        assertThat(check(match, round, teacher, night.minusSeconds(1))).contains(night.minusSeconds(1));
        assertThat(check(match, round, teacher, night)).contains(morning);
        assertThat(check(match, round, teacher, morning)).contains(morning);
        assertThat(check(match, UUID.randomUUID(), teacher, morning)).isEmpty();
        responses.respond(instructor(), match, round, Intent.WANT);
        assertThat(check(match, round, teacher, morning)).isEmpty();
        assertThat(check(match, round, owner.id(), morning)).contains(morning);
        var expires = db.queryForObject("select expires_at from match_round where id=?",
                java.sql.Timestamp.class, round).toInstant();
        assertThat(check(match, round, owner.id(), expires)).isEmpty();
    }

    /** 실제 작업과 동일하게 하나의 트랜잭션에서 판단한다. */
    private Optional<Instant> check(UUID match, UUID round, UUID member, Instant instant) {
        return tx.execute(status -> eligibility.eligibleAt(match, member, "NEW_MATCH", "NEW_MATCH:" + round, instant));
    }
}
