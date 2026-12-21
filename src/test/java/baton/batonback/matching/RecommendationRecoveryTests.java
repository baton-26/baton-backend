package baton.batonback.matching;

import baton.batonback.job.JobFixtures;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 커밋 후 이벤트를 놓친 경우에도 실제 정기 작업에서 양측의 같은 회차를 복구한다. */
@TestPropertySource(properties = {"baton.matching.enabled=true", "baton.matching.delay=PT0.5S"})
class RecommendationRecoveryTests extends RecommendationSupport {

    /** 모집 상태만 저장한 뒤 수동 추천을 호출하지 않고 정기 실행과 양쪽 인증 조회를 검증한다. */
    @Test
    void scheduledBackfillMakesSameRoundVisibleToBothParties() throws Exception {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(rounds(job)).isOne());
        var another = jobs.create(owner, academy, JobFixtures.complete(Instant.now().plusSeconds(7200))).id();
        // 커밋 직후 서버가 종료되어 추천 이벤트가 사라진 상태를 별도 시험 DB에서 재현한다.
        db.update("update job_request set status='OPEN' where id=?", another);
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(rounds(another)).isOne());
        var id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, another);
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, id);
        for (UUID member : new UUID[]{owner.id(), teacher}) {
            mvc.perform(get("/api/v1/recommendations/{id}", id).header("Authorization", bearer(member)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary.roundId").value(round.toString()))
                    .andExpect(jsonPath("$.summary.grade").value("EXACT"));
        }
        assertThat(db.queryForObject("select count(*) from notification where case_id=?", Integer.class, id))
                .isEqualTo(2);
    }

    /** 해당 공고에 저장된 열린 회차만 센다. */
    private int rounds(UUID jobId) {
        return db.queryForObject("""
                select count(*) from match_case m join match_round r on r.case_id=m.id
                where m.job_request_id=? and r.closed_at is null
                """, Integer.class, jobId);
    }
}
