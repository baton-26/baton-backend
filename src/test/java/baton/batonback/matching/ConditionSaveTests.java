package baton.batonback.matching;

import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.shared.BusinessException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 원장과 강사의 실제 저장 경로에서 재응답과 만료의 경계를 확인한다. */
class ConditionSaveTests extends RecommendationSupport {

    @Autowired private RecommendationBatch batch;
    @Autowired private RecommendationResponses responses;
    private UUID id;
    private UUID round;
    private JobDetails raised;

    /** 첫 추천을 만들고 급여 상한 인상안을 준비한다. */
    @BeforeEach
    void recommend() {
        assertThat(batch.fill(job)).isOne();
        id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        round = active();
        raised = edited("30000", "36000");
    }

    /** 실제 변경된 공고의 새 기한과 이전 응답 시각, 알림 취소를 함께 확인한다. */
    @Test
    void ownerKeepsWantAndTeacherDecidesAgain() throws Exception {
        responses.respond(owner, id, round, Intent.WANT);
        var key = confirmation(raised);
        save(raised, key).andExpect(status().isOk()).andExpect(jsonPath("$.conditionVersion").value(2))
                .andExpect(jsonPath("$.rowVersion").value(2));
        save(raised, key).andExpect(status().isConflict());
        assertThat(count("""
                select count(*) from match_round r join match_round p on p.case_id=r.case_id and p.round_no=1
                where r.case_id=? and r.round_no=2 and r.kind='RECONFIRM' and r.changed_side='OWNER'
                and r.owner_intent='WANT' and r.owner_intent_at=p.owner_intent_at and r.instructor_intent is null
                and p.outcome='REPLACED' and r.expires_at-r.sent_at=interval '48 hours'
                and r.job_version=2 and r.instructor_version=1
                """)).isOne();
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on n.id=d.notification_id
                where n.case_id=? and n.kind='NEW_MATCH' and d.delivery_state='PENDING'
                """)).isZero();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='RECONFIRM_REQUEST'",
                UUID.class, id)).containsExactly(teacher);
        assertThat(db.queryForObject("""
                select count(*) from job_event where job_request_id=? and event_type='CONDITION_CHANGED'
                and changes->'before'->>'payMax'='30000' and changes->'after'->>'payMax'='36000'
                """, Integer.class, job)).isOne();
        assertThatThrownBy(() -> responses.respond(instructor(), id, round, Intent.WANT)).isInstanceOf(BusinessException.class);
        assertThat(responses.checkDeadline(id, round)).isFalse();
        responses.respond(instructor(), id, active(), Intent.WANT);
        assertThat(count("select count(*) from interview where case_id=?")).isOne();
    }

    /** 강사 저장은 원장의 기존 희망을 지우며 변경자의 미응답을 자동 희망으로 바꾸지 않는다. */
    @Test
    void profileRequiresConfirmationAndResetsPeersChoice() throws Exception {
        responses.respond(owner, id, round, Intent.WANT);
        var profile = profiles.get(instructor());
        var now = profile.updatedAt();
        var next = conditions(27500);
        var key = profiles.preview(instructor(), 1, now, next, null, null).impact().confirmation();
        assertThatThrownBy(() -> profiles.save(instructor(), 1, now, next, null, null)).isInstanceOf(BusinessException.class);
        var input = Map.of("conditionVersion", 1, "updatedAt", now, "preferences", next, "confirmation", key);
        mvc.perform(put("/api/v1/instructors/me/profile").header("Authorization", bearer(teacher))
                .contentType(MediaType.APPLICATION_JSON).content(codec.writeValueAsBytes(input)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.conditionVersion").value(2));
        assertThat(count("""
                select count(*) from match_round where case_id=? and changed_side='INSTRUCTOR' and round_no=2
                and instructor_intent is null and owner_intent is null
                """)).isOne();
        responses.respond(instructor(), id, active(), Intent.WANT);
        var seen = profiles.get(instructor()).updatedAt();
        var again = conditions(25000);
        var approval = profiles.preview(instructor(), 2, seen, again, null, null);
        profiles.save(instructor(), 2, seen, again, null, null, approval.impact().confirmation());
        assertThat(count("""
                select count(*) from match_round where case_id=? and round_no=3 and instructor_intent='WANT'
                and owner_intent is null
                """)).isOne();
    }

    /** 동시 저장 중 하나만 성공하며 기존 회차 만료 작업은 새 회차를 건드리지 않는다. */
    @Test
    void concurrentSaveAndOldSweepLeaveOnlyOneNewRound() throws Exception {
        var key = confirmation(raised);
        Runnable edit = () -> jobs.revise(owner, job, 1, raised, key);
        assertThat(race(edit, edit)).containsExactlyInAnyOrder(true, false);
        assertThat(responses.checkDeadline(id, round)).isFalse();
        assertThat(count("select count(*) from match_round where case_id=?")).isEqualTo(2);
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='RECONFIRM_REQUEST'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='RECONFIRM_REQUEST'")).isOne();
    }

    /** 양측 희망이 먼저 성사되면 기존 확인으로 면접을 바꿀 수 없다. */
    @Test
    void finalResponseCompetesWithSaving() throws Exception {
        responses.respond(owner, id, round, Intent.WANT);
        var key = confirmation(raised);
        assertThat(race(() -> jobs.revise(owner, job, 1, raised, key),
                () -> responses.respond(instructor(), id, round, Intent.WANT))).containsExactlyInAnyOrder(true, false);
        assertThat(count("select count(*) from match_round where case_id=? and closed_at is null")
                + count("select count(*) from interview where case_id=?")).isOne();
    }

    /** 확인 후 변경안이 달라지거나 거절로 종료되면 기존 확인값을 거부한다. */
    @Test
    void declinesAndTextArePreserved() throws Exception {
        var key = confirmation(raised);
        save(edited("30000", "32000"), key).andExpect(status().isConflict());
        responses.respond(instructor(), id, round, Intent.DECLINE);
        save(raised, key).andExpect(status().isConflict());
        save(raised, confirmation(raised)).andExpect(status().isOk());
        assertThat(count("select count(*) from match_round where case_id=? and outcome='NOT_MATCHED'")).isOne();
        assertThat(count("select count(*) from match_round where case_id=?")).isOne();
    }

    /** 모집 중지 상태에서도 변경 가능하며 안내 수정은 회차와 변경 시각에 영향이 없다. */
    @Test
    void pausedIsEditableAndClosedIsNot() {
        jobs.change(owner, job, 1, JobEvent.Type.PAUSED);
        var text = edited("초등 미술 수업", "새 미술 수업");
        var saved = jobs.revise(owner, job, 2, text, null);
        assertThat(saved.conditionVersion()).isOne();
        assertThat(active()).isEqualTo(round);
        var next = edited("30000", "36000");
        var key = jobs.preview(owner, job, 3, next).impact().confirmation();
        jobs.revise(owner, job, 3, next, key);
        assertThat(active()).isNotEqualTo(round);
        jobs.change(owner, job, 4, JobEvent.Type.CLOSED);
        assertThatThrownBy(() -> jobs.revise(owner, job, 5, text, key)).isInstanceOf(BusinessException.class);
    }

    /** 필수 시간이 맞지 않으면 양측 종료 알림을 만들고 재대조해도 후보가 되지 않는다. */
    @Test
    void incompatibleEndsOnce() {
        var next = edited("\"weekday\":2", "\"weekday\":3");
        var preview = jobs.preview(owner, job, 1, next).impact();
        assertThat(preview.end()).isOne();
        jobs.revise(owner, job, 1, next, preview.confirmation());
        assertThat(count("select count(*) from match_round where case_id=? and outcome='CONDITION_ENDED'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='CONDITION_ENDED'")).isEqualTo(2);
        assertThat(batch.fill(job)).isZero();
    }

    /** 이미 만료된 회차는 변경 종료와 구분하고 동시 만료 처리도 한 번만 반영한다. */
    @Test
    void expiredRoundDoesNotComeBack() throws Exception {
        db.update("update match_round set sent_at=now()-interval '2 days', expires_at=now() where id=?", round);
        var plan = jobs.preview(owner, job, 1, raised).impact();
        assertThat(plan.targets()).isEmpty();
        race(() -> jobs.revise(owner, job, 1, raised, plan.confirmation()), () -> responses.checkDeadline(id, round));
        assertThat(count("select count(*) from match_round where case_id=? and outcome='NOT_MATCHED'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='MATCH_ENDED'")).isOne();
        assertThat(jobs.detail(owner, job).conditionVersion()).isEqualTo(2);
    }

    /** 새 알림 저장 실패 시 이전 회차를 열어 둔 채 공고와 이력도 복구한다. */
    @Test
    void rollsBackWhenNotificationFails() {
        var key = confirmation(raised);
        db.execute("alter table notification add constraint reject_reconfirmation check (case_id <> '" + id
                + "' or kind <> 'RECONFIRM_REQUEST')");
        try {
            assertThatThrownBy(() -> jobs.revise(owner, job, 1, raised, key))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table notification drop constraint reject_reconfirmation");
        }
        assertThat(active()).isEqualTo(round);
        assertThat(jobs.detail(owner, job).rowVersion()).isOne();
        assertThat(count("select count(*) from match_round where case_id=?")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=?")).isOne();
    }

    /** 사용자에게 보인 것과 같은 확인값을 만든다. */
    private String confirmation(JobDetails details) {
        return jobs.preview(owner, job, 1, details).impact().confirmation();
    }

    /** 본인 공고의 전체 수정 요청을 실제 보안 필터에 전달한다. */
    private ResultActions save(JobDetails details, String key) throws Exception {
        var input = Map.of("rowVersion", 1, "details", details, "confirmation", key);
        return mvc.perform(put("/api/v1/job-requests/" + job + "/conditions").header("Authorization", bearer(owner.id()))
                .contentType(MediaType.APPLICATION_JSON).content(codec.writeValueAsBytes(input)));
    }

    /** 활성 회차는 항상 하나여야 한다. */
    private UUID active() {
        return db.queryForObject("select id from match_round where case_id=? and closed_at is null", UUID.class, id);
    }

    /** 테스트 대상 매칭의 변경만 센다. */
    private int count(String query) {
        return db.queryForObject(query, Integer.class, id);
    }

    /** 차단은 조건 불일치와 내부 사유를 구분하고 상대에게는 일반 종료만 전달한다. */
    @Test
    void restrictionPreventsReconfirmation() {
        var previous = confirmation(raised);
        db.update("insert into account_block(id,blocker_id,blocked_id,started_at) values (?,?,?,now())",
                UUID.randomUUID(), teacher, owner.id());
        assertThatThrownBy(() -> jobs.revise(owner, job, 1, raised, previous)).isInstanceOf(BusinessException.class);
        var latest = jobs.preview(owner, job, 1, raised).impact();
        assertThat(latest.end()).isOne();
        jobs.revise(owner, job, 1, raised, latest.confirmation());
        assertThat(count("select count(*) from match_case where id=? and close_reason='RESTRICTED'")).isOne();
        assertThat(count("select count(*) from match_round where case_id=? and kind='RECONFIRM'")).isZero();
        assertThat(count("select count(*) from notification where case_id=? and kind='MATCH_ENDED'")).isEqualTo(2);
    }

    /** 공고 마감이 가까우면 미리보기와 실제 응답 기한은 모두 그 시각을 넘지 않는다. */
    @Test
    void shortensTheWindowToRecruitmentDeadline() {
        db.update("update job_request set closes_at=now()+interval '2 hours' where id=?", job);
        var next = edited("30000", "37000");
        var preview = jobs.preview(owner, job, 1, next);
        assertThat(preview.impact().targets().getFirst().expiresAt()).isEqualTo(next.closesAt());
        jobs.revise(owner, job, 1, next, preview.impact().confirmation());
        assertThat(count("""
                select count(*) from match_round r join match_case m on m.id=r.case_id
                join job_request j on m.job_request_id=j.id
                where r.case_id=? and r.closed_at is null and r.expires_at=j.closes_at
                """)).isOne();
    }
}
