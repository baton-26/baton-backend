package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 실제 스프링 이벤트와 작업자를 켜서 커밋 직후 생성되는 추천을 확인한다. */
@TestPropertySource(properties = {"baton.matching.enabled=true", "baton.matching.delay=PT1H",
        "baton.matching.deadline-delay=PT0.5S", "baton.matching.capacity=1"})
class RecommendationTriggerTests extends RecommendationSupport {

    @Autowired private RecommendationResponses responses;

    /** 정기 실행을 기다리지 않고 거절 직후 빈 한 자리만 다른 강사에게 돌아간다. */
    @Test
    void declineFillsVacancyAfterCommit() {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isOne());
        var next = searching(31500);
        var id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, id);
        responses.respond(owner, id, round, Intent.DECLINE);
        responses.respond(owner, id, round, Intent.DECLINE);
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(db.queryForList("""
                select instructor_id from match_case where job_request_id=? and state='RESPONDING'
                """, UUID.class, job)).containsExactly(next));
        assertThat(db.queryForObject("select count(*) from notification where case_id=? and kind='MATCH_ENDED'",
                Integer.class, id)).isOne();
    }

    /** 추천 순회 주기는 한 시간이어도 기한 점검이 만료를 커밋하면 다른 한 명을 즉시 추천한다. */
    @Test
    void schedulerExpiresAndRefillsOnlyTheVacancy() {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isOne());
        var next = searching(31500);
        var id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        db.update("""
                update match_round set sent_at=now()-interval '48 hours', expires_at=now() where case_id=?
                """, id);
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(db.queryForList("""
                select instructor_id from match_case where job_request_id=? and state='RESPONDING'
                """, UUID.class, job)).containsExactly(next));
        assertThat(db.queryForObject("select count(*) from notification where case_id=? and kind='MATCH_ENDED'",
                Integer.class, id)).isEqualTo(2);
        assertThat(count()).isOne();
    }

    /** 정기 실행보다 먼저 구직 시작과 모집 시작이 각각 동작한다. */
    @Test
    void createsAfterSearchAndRecruitmentCommits() {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isOne());
        open();
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isEqualTo(2));
    }

    /** 본인이 실제로 받은 추천만 센다. */
    private int count() {
        return db.queryForObject("select count(*) from notification where recipient_id=? and kind='NEW_MATCH'",
                Integer.class, teacher);
    }
}
