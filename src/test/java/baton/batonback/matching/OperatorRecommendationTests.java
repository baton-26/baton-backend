package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendOne;
import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.query.OperatorCandidateQuery;
import baton.batonback.matching.domain.operation.OperatorRecommendation;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 운영자 추천의 자격 재검사, 기존 회차 보존, 자동 추천과의 동시성을 검증한다. */
class OperatorRecommendationTests extends RecommendationSupport {

    @Autowired private OperatorCandidateQuery candidates;
    @Autowired private RecommendOne writer;
    @Autowired private RecommendationBatch batch;
    @Autowired private StringRedisTemplate redis;
    private CurrentUser operator;
    private String token;

    /** 실제 권한을 확인하는 운영자 계정을 준비한다. */
    @BeforeEach
    void login() {
        operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
        token = bearer(operator.id());
    }

    /** 응답 유실 후 재시도는 후보 ID가 만료된 경우에도 첫 회차를 반환한다. */
    @Test
    void replaysOriginalReceiptAndProtectsAttribution() throws Exception {
        var request = input();
        var response = send(token, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.roundNo").value(1)).andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        var id = UUID.fromString(codec.readTree(response).get("caseId").asString());
        redis.delete("baton:matching:candidate:" + operator.id() + ":" + job + ":" + request.candidateId());
        assertThat(send(token, request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .isEqualTo(response);
        send(token, new OperatorRecommendation(job, request.candidateId(), request.jobVersion() + 1,
                request.instructorVersion(), request.requestId())).andExpect(status().isConflict());
        assertThat(db.queryForObject("select created_by from match_case where id=? and source='OPERATOR'",
                UUID.class, id)).isEqualTo(operator.id());
        assertThat(count("select count(*) from audit_event where target_id=? and action='RECOMMEND'", id)).isOne();
        assertThat(count("""
                select count(*) from progress_event where case_id=? and event_type='OPERATOR_RECOMMENDED'
                    and visibility='OPERATOR_ONLY' and actor_id=?
                """, id, operator.id())).isOne();
        assertSingleRound();
        for (var member : List.of(teacher, owner.id())) {
            var detail = mvc.perform(get("/api/v1/recommendations/" + id).header("Authorization", bearer(member)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(detail).doesNotContain("source", "OPERATOR", operator.id().toString(),
                    request.candidateId().toString(), request.requestId().toString());
        }
    }

    /** 5명을 선발한 뒤 남은 자격 있는 한 명에게만 운영자가 추가 전송할 수 있다. */
    @Test
    void bypassesOnlyAutomaticCapacity() {
        for (int i = 0; i < 5; i++) searching(25000);
        assertThat(batch.fill(job)).isEqualTo(5);
        var remaining = input();
        assertThat(batch.fill(job)).isZero();
        writer.send(operator, remaining);
        assertThat(count("select count(*) from match_case where job_request_id=?", job)).isEqualTo(6);
        assertThat(candidates.list(operator, job, null, 10).items()).isEmpty();
    }

    /** 본인과 공고에 발급된 번호 및 필수값을 검사한다. */
    @Test
    void rejectsWrongActorAndBadRequests() throws Exception {
        var input = input();
        send(bearer(owner.id()), input).andExpect(status().isForbidden());
        send(bearer(teacher), input).andExpect(status().isForbidden());
        send(bearer(member("OPERATOR")), input).andExpect(status().isNotFound());
        send(token, new OperatorRecommendation(open(), input.candidateId(), input.jobVersion(),
                input.instructorVersion(), input.requestId())).andExpect(status().isNotFound());
        mvc.perform(post(path(job)).contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                .content("{}")).andExpect(status().isBadRequest());
        assertThat(count("select count(*) from match_case where job_request_id=?", job)).isZero();
    }

    /** 양쪽 조건 버전, 필수 충돌, 재검수와 마감을 저장 직전에 다시 확인한다. */
    @Test
    void rejectsStaleAndIneligibleCandidates() throws Exception {
        var seen = input();
        db.update("update job_request set condition_version=condition_version+1 where id=?", job);
        send(token, seen).andExpect(status().isConflict());
        var revised = input();
        db.update("update instructor_profile set condition_version=condition_version+1 where account_id=?", teacher);
        send(token, revised).andExpect(status().isConflict());
        db.update("update instructor_slot set weekday=5 where instructor_id=?", teacher);
        send(token, input()).andExpect(status().isConflict());
        db.update("update instructor_slot set weekday=2 where instructor_id=?", teacher);
        var valid = input();
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        send(token, valid).andExpect(status().isConflict());
        db.update("update academy set verification_status='APPROVED' where id=?", academy);
        db.update("update job_request set closes_at=now() where id=?", job);
        send(token, valid).andExpect(status().isConflict());
        assertThat(count("select count(*) from match_case where job_request_id=?", job)).isZero();
    }

    /** 전송 직전 등록한 차단·정지·제외는 기존에 받은 번호로도 우회할 수 없다. */
    @Test
    void rechecksRestrictionsBeforeSaving() throws Exception {
        var request = input();
        db.update("insert into account_block(id,blocker_id,blocked_id,started_at) values (?,?,?,now())",
                UUID.randomUUID(), teacher, owner.id());
        send(token, request).andExpect(status().isConflict());
        db.update("update account_block set ended_at=now() where blocker_id=?", teacher);
        db.update("update account set status='SUSPENDED' where id=?", teacher);
        send(token, request).andExpect(status().isConflict());
        db.update("update account set status='ACTIVE' where id=?", teacher);
        profiles.exclude(instructor(), "은하미술", "4719000000", null);
        send(token, request).andExpect(status().isConflict());
        assertThat(count("select count(*) from notification where recipient_id=?", teacher)).isZero();
    }

    /** 재추천은 대기 또는 변경 예외를 따르며 이전 출처와 처리자, 첫 영수증이 유지된다. */
    @Test
    void keepsSourceAcrossAutomaticAndManualRounds() {
        assertThat(batch.fill(job)).isOne();
        var id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        close(id);
        assertThat(candidates.list(operator, job, null, 10).items()).isEmpty();
        db.update("update match_case set closed_at=now()-interval '14 days' where id=?", id);
        var manual = input();
        var second = writer.send(operator, manual);
        assertThat(second.caseId()).isEqualTo(id);
        assertThat(second.roundNo()).isEqualTo(2);
        assertThat(count("select count(*) from match_case where id=? and source='OPERATOR' and created_by=?",
                id, operator.id())).isOne();
        close(id);
        db.update("update job_request set condition_changed_at=now(),condition_version=condition_version+1 where id=?", job);
        assertThat(batch.fill(job)).isOne();
        assertThat(writer.send(operator, manual)).isEqualTo(second);
        assertThat(count("select count(*) from match_case where id=? and source='SERVER' and created_by is null", id)).isOne();
        assertThat(count("""
                select count(*) from progress_event where case_id=? and actor_id=? and details->>'roundId'=?
                """, id, operator.id(), second.roundId().toString())).isOne();
        close(id);
        db.update("update match_case set close_reason='NOT_HIRED',closed_at=now()-interval '30 days' where id=?", id);
        assertThat(candidates.list(operator, job, null, 10).items()).isEmpty();
    }

    /** 서로 다른 트랜잭션에서 같은 요청을 보내면 둘 다 성공하고 한 번만 저장된다. */
    @Test
    void concurrentDuplicateUsesOneReceipt() throws Exception {
        var request = input();
        assertThat(race(() -> writer.send(operator, request), () -> writer.send(operator, request))).containsOnly(true);
        assertSingleRound();
        assertThatThrownBy(() -> writer.send(operator, new OperatorRecommendation(job, request.candidateId(),
                request.jobVersion(), request.instructorVersion(), UUID.randomUUID()))).isInstanceOf(BusinessException.class);
    }

    /** 자동 추천과 직접 추천은 같은 강사·공고 조합에서 열린 회차를 하나만 만든다. */
    @Test
    void racesWithAutomaticRecommendation() throws Exception {
        var manual = input();
        var automatic = selection.page(job, null, 10).candidates().getFirst();
        race(() -> writer.send(operator, manual), () -> writer.save(automatic, 5));
        assertSingleRound();
    }

    /** 강사 쪽 알림 저장이 실패하면 회차와 첫 수신자 알림을 함께 취소하며 재시도가 가능하다. */
    @Test
    void rollsBackFailedDeliveryAndAllowsRetry() {
        var request = input();
        db.execute("alter table notification add constraint test_reject_manual check (recipient_id <> '" + teacher + "')");
        try {
            assertThatThrownBy(() -> writer.send(operator, request)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(count("select count(*) from match_case where job_request_id=?", job)).isZero();
            assertThat(count("select count(*) from notification where recipient_id=?", owner.id())).isZero();
            assertThat(count("select count(*) from progress_event where actor_id=?", operator.id())).isZero();
        } finally {
            db.execute("alter table notification drop constraint test_reject_manual");
        }
        writer.send(operator, request);
        assertSingleRound();
    }

    /** 동일 조합의 단일 진행 건과 알림 수를 확인한다. */
    private void assertSingleRound() {
        assertThat(count("select count(*) from match_case where job_request_id=?", job)).isOne();
        assertThat(count("select count(*) from match_round r join match_case m on m.id=r.case_id where m.job_request_id=?",
                job)).isOne();
        assertThat(count("select count(*) from notification where recipient_id in (?,?) and kind='NEW_MATCH'",
                owner.id(), teacher)).isEqualTo(2);
    }

    /** 현재 자격을 만족하는 유일한 후보를 선택한다. */
    private OperatorRecommendation input() {
        var item = candidates.list(operator, job, null, 10).items().getFirst();
        return new OperatorRecommendation(job, item.candidateId(), item.jobVersion(), item.instructorVersion(),
                UUID.randomUUID());
    }

    /** 운영자 화면이 전송하는 필드만 보낸다. */
    private ResultActions send(String authorization, OperatorRecommendation request) throws Exception {
        var body = Map.of("candidateId", request.candidateId(), "requestId", request.requestId(),
                "jobVersion", request.jobVersion(), "instructorVersion", request.instructorVersion());
        return mvc.perform(post(path(request.jobId())).header("Authorization", authorization)
                .contentType(MediaType.APPLICATION_JSON).content(codec.writeValueAsString(body)));
    }

    /** 직접 추천 작성 경로다. */
    private String path(UUID id) {
        return "/api/v1/admin/job-requests/" + id + "/recommendations";
    }

    /** 현재 회차만 종료하고 차기 추천 자격을 검증한다. */
    private void close(UUID id) {
        db.update("update match_round set outcome='NOT_MATCHED',closed_at=now() where case_id=? and closed_at is null", id);
        db.update("update match_case set state='CLOSED',close_reason='NOT_MATCHED',closed_at=now() where id=?", id);
    }

    /** 테스트 격리 범위의 행 개수만 확인한다. */
    private int count(String sql, Object... args) {
        return db.queryForObject(sql, Integer.class, args);
    }
}
