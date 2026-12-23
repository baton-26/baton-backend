package baton.batonback.matching;

import baton.batonback.job.domain.JobEvent;
import baton.batonback.matching.application.command.InterviewProposals;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import java.time.Instant;
import java.util.List;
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
    @Autowired private InterviewProposals proposals;

    /** 서비스가 켜진 상태에서 정기 점검이 모든 후보가 지난 면접의 원장에게만 안내한다. */
    @Test
    void schedulerRequestsNewInterviewSlots() {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isOne());
        var id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, id);
        responses.respond(owner, id, round, Intent.WANT);
        responses.respond(instructor(), id, round, Intent.WANT);
        var start = Instant.ofEpochSecond((Instant.now().getEpochSecond() / 1800 + 4) * 1800);
        proposals.propose(owner, id, 1, List.of(new Time(start, start.plusSeconds(1800)),
                new Time(start.plusSeconds(1800), start.plusSeconds(3600)),
                new Time(start.plusSeconds(3600), start.plusSeconds(5400))), "테스트 장소");
        db.update("""
                update interview_slot set start_at=start_at-interval '1 day', end_at=end_at-interval '1 day'
                where case_id=?
                """, id);
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(db.queryForList("""
                select recipient_id from notification where case_id=? and kind='SLOT_REPROPOSE_REQUEST'
                """, UUID.class, id)).containsExactly(owner.id()));
    }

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

    /** 기존 매칭이 없는 공고도 조건이 완화되면 정기 작업 전에 즉시 다시 대조한다. */
    @Test
    void relaxedJobConditionsFindNewTeachersAfterCommit() {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isOne());
        var otherDay = edited("\"weekday\":2", "\"weekday\":3");
        job = jobs.create(owner, academy, otherDay).id();
        jobs.change(owner, job, 0, JobEvent.Type.OPENED);
        var next = edited("\"weekday\":3", "\"weekday\":2");
        var impact = jobs.preview(owner, job, 1, next).impact();
        assertThat(impact.targets()).isEmpty();
        assertThat(count()).isOne();
        jobs.revise(owner, job, 1, next, impact.confirmation());
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isEqualTo(2));
    }
}
