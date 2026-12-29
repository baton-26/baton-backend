package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.matching.domain.matchcase.MatchCase.State;
import baton.batonback.platform.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 로그인과 PostgreSQL에서 응답 권한, 직렬화와 알림의 원자성을 확인한다. */
class RecommendationResponseTests extends RecommendationSupport {

    @Autowired private RecommendationResponses responses;
    @Autowired private RecommendationBatch batch;
    private UUID id;
    private UUID round;

    /** 매번 실제 대조 결과로 첫 회차를 연다. */
    @BeforeEach
    void recommend() {
        assertThat(batch.fill(job)).isOne();
        id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        round = currentRound();
    }

    /** 학원 재검수는 새 추천만 멈추고 이미 전송한 추천의 유효한 두 응답을 보존한다. */
    @Test
    void acceptsExistingResponsesDuringReverification() throws Exception {
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        respond(bearer(owner.id()), round, "WANT").andExpect(status().isOk());
        respond(bearer(teacher), round, "WANT").andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("INTERVIEWING"));
        assertThat(count("select count(*) from interview where case_id=? and state='SCHEDULING'")).isOne();
    }

    /** 재추천은 기존 매칭에 새 회차를 연다. */
    private UUID currentRound() {
        return db.queryForObject("select id from match_round where case_id=? and closed_at is null", UUID.class, id);
    }

    /** 앱 인증 헤더로 화면에서 확인한 회차와 선택만 전송한다. */
    private ResultActions respond(String token, UUID roundId, String intent) throws Exception {
        return mvc.perform(post("/api/v1/recommendations/{id}/respond", id)
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"roundId":"%s","intent":"%s"}
                        """.formatted(roundId, intent)));
    }

    /** 다른 테스트에서 남긴 매칭이 결과에 섞이지 않게 한다. */
    private int count(String sql) {
        return db.queryForObject(sql, Integer.class, id);
    }

    /** 현재 매칭의 진행 상태를 조회한다. */
    private String state() {
        return db.queryForObject("select state from match_case where id=?", String.class, id);
    }

    /** 희망 대기 때 자기 안내만 취소하며 성사 뒤 재전송해도 일정과 이력이 다시 생기지 않는다. */
    @Test
    void onlyBothWantsStartSchedulingOnce() throws Exception {
        var first = bearer(teacher);
        var second = bearer(owner.id());
        for (int i = 0; i < 2; i++) {
            var result = respond(first, round, "WANT").andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("RESPONDING"))
                    .andExpect(jsonPath("$.myIntent").value("WANT")).andReturn();
            assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .doesNotContain("ownerIntent", "instructorIntent", "phone", "email", "venue",
                            teacher.toString(), owner.id().toString(), "은하미술", "closeReason");
        }
        assertThat(count("select count(*) from interview where case_id=?")).isZero();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTENT_RECORDED'")).isOne();
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on n.id=d.notification_id
                where n.case_id=? and delivery_state='PENDING'
                """)).isOne();
        for (String token : List.of(second, second, first)) {
            respond(token, round, "WANT").andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("INTERVIEWING"));
        }
        respond(first, round, "DECLINE").andExpect(status().isConflict());
        assertThat(state()).isEqualTo("INTERVIEWING");
        assertThat(count("select count(*) from interview where case_id=? and state='SCHEDULING' and schedule_version=1")).isOne();
        assertThat(count("select count(*) from match_round where case_id=? and outcome='MATCHED' and closed_at is not null")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='MATCHED'")).isEqualTo(2);
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='MATCHED'")).isOne();
    }

    /** 희망 철회는 거절 시각으로 즉시 종료하고 상대에게만 일반 종료를 알린다. */
    @Test
    void withdrawThenRetryAndRejectStaleRound() throws Exception {
        var token = bearer(owner.id());
        respond(token, round, "WANT").andExpect(status().isOk());
        for (int i = 0; i < 2; i++) {
            respond(token, round, "DECLINE").andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("CLOSED"));
        }
        respond(bearer(teacher), round, "WANT").andExpect(status().isConflict());
        assertThat(count("""
                select count(*) from match_case m join match_round r on r.case_id=m.id where m.id=?
                and m.closed_at=r.closed_at and r.closed_at=r.owner_intent_at and r.owner_intent='DECLINE'
                and m.close_reason='NOT_MATCHED' and r.outcome='NOT_MATCHED'
                """)).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='MATCH_ENDED'",
                UUID.class, id)).containsExactly(teacher);
        assertThat(batch.fill(job)).isZero();
        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(31500), null, null);
        assertThat(batch.fill(job)).isOne();
        assertThat(currentRound()).isNotEqualTo(round);
        respond(token, round, "DECLINE").andExpect(status().isConflict());
        assertThat(state()).isEqualTo("RESPONDING");
    }

    /** 서버가 회원과 학원 소유권을 판단한다. 차단과 정지 여부를 오류로 노출하지 않는다. */
    @Test
    void validatesMembershipRestrictionsAndInput() throws Exception {
        var token = bearer(teacher);
        respond(bearer(member("OWNER")), round, "WANT").andExpect(status().isNotFound());
        respond(bearer(member("OPERATOR")), round, "WANT").andExpect(status().isForbidden());
        respond(token, round, "YES").andExpect(status().isBadRequest());
        respond(token, UUID.randomUUID(), "WANT").andExpect(status().isConflict());
        db.update("update account set status='SUSPENDED' where id=?", owner.id());
        respond(token, round, "WANT").andExpect(status().isNotFound());
        db.update("update account set status='ACTIVE' where id=?", owner.id());
        db.update("insert into account_block(id,blocker_id,blocked_id,started_at) values (?,?,?,now())",
                UUID.randomUUID(), teacher, owner.id());
        respond(bearer(owner.id()), round, "DECLINE").andExpect(status().isNotFound());
        assertThat(count("select count(*) from match_round where case_id=? and owner_intent is null and instructor_intent is null")).isOne();
    }

    /** 제외한 학원에 대해서는 상대가 종료 사유를 추측할 수 있는 별도 오류를 반환하지 않는다. */
    @Test
    void exclusionClosesWaitingRecommendationAsDeclined() throws Exception {
        responses.respond(instructor(), id, round, Intent.WANT);
        profiles.exclude(instructor(), "은하미술", "4719000000", null);
        respond(bearer(owner.id()), round, "WANT").andExpect(status().isConflict());
        assertThat(count("select count(*) from match_round where case_id=? and instructor_intent='DECLINE'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='MATCH_ENDED'")).isOne();
    }

    /** 조율 단계에서 제외하면 면접까지 끝나고, 다시 매칭될 때 이전 추천 회차를 보존한다. */
    @Test
    void exclusionAfterMatchingCancelsSchedulingAndPreservesPreviousRound() {
        responses.respond(owner, id, round, Intent.WANT);
        responses.respond(instructor(), id, round, Intent.WANT);
        var exclusion = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(state()).isEqualTo("CLOSED");
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
        assertThat(count("select count(*) from match_round where case_id=? and outcome='MATCHED'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERVIEW_CANCELLED'")).isOne();
        profiles.remove(instructor(), exclusion.id());
        assertThat(batch.fill(job)).isZero();
        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(31500), null, null);
        assertThat(batch.fill(job)).isOne();
        var next = currentRound();
        responses.respond(owner, id, next, Intent.WANT);
        responses.respond(instructor(), id, next, Intent.WANT);
        assertThat(count("select count(*) from interview where case_id=? and state='SCHEDULING' and schedule_version=2")).isOne();
        assertThat(count("select count(*) from match_round where case_id=? and outcome='MATCHED'")).isEqualTo(2);
    }

    /** 409를 반환할 때 트랜잭션이 되돌아가 만료 처리가 사라지지 않는지 확인한다. */
    @Test
    void lateRequestCommitsExpirationBeforeReturningConflict() throws Exception {
        db.update("update match_round set sent_at=now()-interval '1 day', expires_at=now()-interval '1 hour' where id=?", round);
        var token = bearer(teacher);
        for (int i = 0; i < 2; i++) {
            respond(token, round, "WANT").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        }
        assertThat(count("""
                select count(*) from match_case m join match_round r on r.case_id=m.id where m.id=?
                  and m.closed_at=r.expires_at and r.closed_at=r.expires_at and r.instructor_intent is null
                  and m.state='CLOSED' and r.outcome='NOT_MATCHED'
                """)).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='MATCH_ENDED'")).isEqualTo(2);
    }

    /** 양쪽이 동시에 희망해도 성공한 조율 시작은 한 번뿐이다. */
    @Test
    void serializesTwoWants() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> choose(owner, barrier));
            var right = pool.submit(() -> choose(instructor(), barrier));
            assertThat(List.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(State.RESPONDING, State.INTERVIEWING);
        }
        assertThat(count("select count(*) from interview where case_id=?")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='MATCHED'")).isOne();
    }

    /** 두 요청이 각자의 트랜잭션을 열기 전에 출발 시각을 맞춘다. */
    private State choose(CurrentUser user, CyclicBarrier barrier) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        return responses.respond(user, id, round, Intent.WANT).orElseThrow().state();
    }

    /** 알림 실패는 두 번째 응답과 면접 생성만 되돌린다. 첫 응답은 유지한다. */
    @Test
    void failedNotificationRollsBackSecondAnswer() {
        responses.respond(owner, id, round, Intent.WANT);
        db.execute("alter table notification add constraint test_match_notice check (case_id <> '" + id
                + "' or kind <> 'MATCHED')");
        try {
            assertThatThrownBy(() -> responses.respond(instructor(), id, round, Intent.WANT))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(state()).isEqualTo("RESPONDING");
            assertThat(count("select count(*) from interview where case_id=?")).isZero();
            assertThat(count("select count(*) from match_round where case_id=? and owner_intent='WANT' and instructor_intent is null")).isOne();
        } finally {
            db.execute("alter table notification drop constraint test_match_notice");
        }
        responses.respond(instructor(), id, round, Intent.WANT);
        assertThat(state()).isEqualTo("INTERVIEWING");
    }
}
