package baton.batonback.matching;

import baton.batonback.matching.application.command.WriteOperatorNote;
import baton.batonback.matching.domain.operation.OperatorNote;
import baton.batonback.matching.domain.operation.OperatorNote.Kind;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.application.command.AccountBlocks;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 운영 이력의 공개 범위와 수신 자격, 이력과 알림의 원자성을 실제 DB에서 검사한다. */
class OperatorNoteTests extends HiringSupport {

    private static final String ROOT = "/api/v1/";
    private static final String NOTICE = "시간 조율을 확인해 주세요.";
    private static final String MEMO = "운영팀 전용 후속 검토";
    @Autowired private WriteOperatorNote writer;
    @Autowired private AccountBlocks blocks;
    private CurrentUser operator;
    private String operatorToken;
    private String ownerToken;
    private String teacherToken;

    /** 실제 로그인 필터를 통과할 운영자와 양쪽 당사자를 준비한다. */
    @BeforeEach
    void prepareMembers() {
        operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
        operatorToken = bearer(operator.id());
        ownerToken = bearer(owner.id());
        teacherToken = bearer(teacher);
    }

    /** 진행 중인 매칭이 전혀 없는 공고에도 원장 한 명만 안내를 받는다. */
    @Test
    void deliversJobNoticeOnlyToOwnerAndKeepsWaitingTime() throws Exception {
        var empty = open();
        var before = adminDetail("job-requests", empty).get("summary").get("waitingSince");
        send("internal-memos", "jobRequestId", empty, MEMO).andExpect(status().isCreated());
        send("notices", "jobRequestId", empty, NOTICE).andExpect(status().isCreated());
        var after = adminDetail("job-requests", empty);
        assertThat(after.get("summary").get("waitingSince")).isEqualTo(before);
        assertThat(after.get("history").toString()).contains(MEMO, NOTICE, "INTERNAL_MEMO", "OPERATOR_NOTICE");
        assertThat(db.queryForObject("select count(*) from match_case where job_request_id=?", Integer.class, empty))
                .isZero();
        assertThat(db.queryForList("select recipient_id from notification where job_request_id=?",
                UUID.class, empty)).containsExactly(owner.id());
        var response = read(ownerToken, "jobRequestId=" + empty).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andReturn().getResponse();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains(NOTICE).doesNotContain(MEMO);
        read(teacherToken, "jobRequestId=" + empty).andExpect(status().isNotFound());
        read(bearer(member("OWNER")), "jobRequestId=" + empty).andExpect(status().isNotFound());
        var notification = db.queryForObject("select id from notification where job_request_id=?", UUID.class, empty);
        openNotification(ownerToken, notification).andExpect(jsonPath("$.destination.screen").value("JOB_NOTICES"))
                .andExpect(jsonPath("$.destination.resourceId").value(empty.toString()));
    }

    /** 양쪽 수신자와 운영자 권한을 분리하고 메모로 지연 시각을 갱신하지 않는다. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void separatesMemoFromMemberResponseAuditAndDelivery(CapturedOutput output) throws Exception {
        db.update("update progress_event set occurred_at=occurred_at-interval '25 hours' where case_id=?", id);
        var before = adminDetail("matches", id).get("summary");
        send("internal-memos", "caseId", id, MEMO).andExpect(status().isCreated());
        assertThat(notices("OPERATOR_NOTICE")).isZero();
        send("notices", "caseId", id, NOTICE).andExpect(status().isCreated());
        var detail = adminDetail("matches", id);
        assertThat(detail.get("summary")).isEqualTo(before);
        assertThat(before.get("delayed").asBoolean()).isTrue();
        assertThat(detail.get("history").toString()).contains(MEMO, NOTICE).doesNotContain(operator.id().toString());
        var recipients = db.queryForList("""
                select recipient_id from notification where case_id=? and kind='OPERATOR_NOTICE'
                """, UUID.class, id);
        assertThat(recipients).containsExactlyInAnyOrder(teacher, owner.id());
        assertThat(count("""
                select count(*) from notification_delivery d join notification n on d.notification_id=n.id
                where n.case_id=? and n.kind='OPERATOR_NOTICE'
                """)).isZero();
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERNAL_MEMO'")).isZero();
        for (var token : List.of(ownerToken, teacherToken)) {
            var response = read(token, "caseId=" + id).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1)).andReturn().getResponse();
            assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains(NOTICE)
                    .doesNotContain(MEMO, "actorId", "details", "recipients", "requestId", "INTERNAL_MEMO",
                            operator.id().toString(), teacher.toString(), owner.id().toString());
            var inbox = mvc.perform(get(ROOT + "notifications").header("Authorization", token))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(inbox.getContentAsString(StandardCharsets.UTF_8)).contains("OPERATOR_NOTICE")
                    .doesNotContain(NOTICE, MEMO, "INTERNAL_MEMO");
        }
        assertThat(count("""
                select count(*) from audit_event where target_id=? and action in ('ADD_INTERNAL_MEMO','SEND_OPERATOR_NOTICE')
                """)).isEqualTo(2);
        assertThat(new OperatorNote(UUID.randomUUID(), new Target(null, id), Kind.INTERNAL_MEMO, MEMO)
                .toString()).doesNotContain(MEMO);
        assertThat(output.getAll()).doesNotContain(MEMO, NOTICE);
    }

    /** 알림을 열고 나서 차단된 매칭도 안내 본문을 조회할 때 다시 검사한다. */
    @Test
    void checksAccessAgainAfterOpeningNotification() throws Exception {
        send("notices", "caseId", id, NOTICE).andExpect(status().isCreated());
        var notification = db.queryForObject("""
                select id from notification where case_id=? and recipient_id=? and kind='OPERATOR_NOTICE'
                """, UUID.class, id, teacher);
        openNotification(ownerToken, notification).andExpect(status().isNotFound());
        openNotification(teacherToken, notification).andExpect(status().isOk())
                .andExpect(jsonPath("$.destination.screen").value("MATCH_NOTICES"))
                .andExpect(jsonPath("$.destination.resourceId").value(id.toString()));
        read(bearer(member("INSTRUCTOR")), "caseId=" + id).andExpect(status().isNotFound());
        read(operatorToken, "caseId=" + id).andExpect(status().isForbidden());
        blocks.block(instructor(), id);
        read(teacherToken, "caseId=" + id).andExpect(status().isNotFound());
        read(ownerToken, "caseId=" + id).andExpect(status().isNotFound());
        send("notices", "caseId", id, NOTICE).andExpect(status().isConflict());
        assertThat(notices("OPERATOR_NOTICE")).isEqualTo(2);
    }

    /** 작성 권한과 대상, 식별 가능한 문구를 검사하고 오류에 입력 내용을 싣지 않는다. */
    @Test
    void rejectsInvalidRequestsWithoutSaving() throws Exception {
        var request = Map.of("requestId", UUID.randomUUID(), "caseId", id, "message", NOTICE);
        write(ownerToken, "internal-memos", request).andExpect(status().isForbidden());
        write(teacherToken, "notices", request).andExpect(status().isForbidden());
        write(operatorToken, "notices", Map.of("requestId", UUID.randomUUID(), "message", NOTICE))
                .andExpect(status().isBadRequest());
        write(operatorToken, "notices", Map.of("requestId", UUID.randomUUID(), "message", NOTICE,
                "caseId", id, "jobRequestId", job)).andExpect(status().isBadRequest());
        send("notices", "caseId", UUID.randomUUID(), NOTICE).andExpect(status().isNotFound());
        send("internal-memos", "jobRequestId", UUID.randomUUID(), MEMO).andExpect(status().isNotFound());
        read(ownerToken, "caseId=" + id + "&jobRequestId=" + job).andExpect(status().isBadRequest());
        for (String text : List.of("   ", "연락처 010-0000-0000", "은하미술학원", "x@example.invalid",
                "<b>안내</b>", "x".repeat(1001))) {
            var response = send("notices", "caseId", id, text).andExpect(status().isBadRequest())
                    .andReturn().getResponse();
            if (!text.isBlank()) assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain(text);
        }
        assertThat(notices("OPERATOR_NOTICE")).isZero();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERNAL_MEMO'")).isZero();
    }

    /** 중복한 두 트랜잭션은 최초 결과로 수렴하며 다른 요청으로 바꿔 보내면 충돌한다. */
    @Test
    void concurrentRetryCreatesOneHistoryAndOneNotificationPerParty() throws Exception {
        var key = UUID.randomUUID();
        var note = new OperatorNote(key, new Target(null, id), Kind.OPERATOR_NOTICE, NOTICE);
        assertThat(race(() -> writer.write(operator, note), () -> writer.write(operator, note))).containsOnly(true);
        var same = Map.of("requestId", key, "caseId", id, "message", NOTICE);
        var first = write(operatorToken, "notices", same).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertThat(write(operatorToken, "notices", same).andReturn().getResponse().getContentAsString())
                .isEqualTo(first);
        write(operatorToken, "internal-memos", same).andExpect(status().isConflict());
        write(operatorToken, "notices", Map.of("requestId", key, "caseId", id, "message", "다른 안내"))
                .andExpect(status().isConflict());
        write(operatorToken, "notices", Map.of("requestId", key, "jobRequestId", job, "message", NOTICE))
                .andExpect(status().isConflict());
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='OPERATOR_NOTICE'")).isOne();
        assertThat(count("select count(*) from audit_event where target_id=? and action='SEND_OPERATOR_NOTICE'")).isOne();
        assertThat(notices("OPERATOR_NOTICE")).isEqualTo(2);
    }

    /** 기록 종류는 경로로 결정하며 수신 대상이 없는 메모를 중복 저장하지 않는다. */
    @Test
    void memoRetryKeepsVisibilityAndDoesNotNotifyAnyone() throws Exception {
        var key = UUID.randomUUID();
        var body = Map.of("requestId", key, "caseId", id, "message", MEMO);
        write(operatorToken, "internal-memos", body).andExpect(status().isCreated());
        write(operatorToken, "internal-memos", body).andExpect(status().isCreated());
        write(operatorToken, "notices", body).andExpect(status().isConflict());
        assertThat(count("""
                select count(*) from progress_event where case_id=? and event_type='INTERNAL_MEMO'
                    and visibility='OPERATOR_ONLY' and details->'recipients'='[]'::jsonb
                """)).isOne();
        assertThat(notices("OPERATOR_NOTICE")).isZero();
        read(teacherToken, "caseId=" + id).andExpect(jsonPath("$.items").isEmpty());
    }

    /** 두 번째 수신자 알림이 실패하면 앞서 만든 원장 알림, 이력, 감사도 모두 취소된다. */
    @Test
    void rollsBackOnSecondNotificationFailure() {
        var note = new OperatorNote(UUID.randomUUID(), new Target(null, id), Kind.OPERATOR_NOTICE, NOTICE);
        db.execute("alter table notification add constraint fail_operator_delivery check (case_id <> '" + id
                + "' or recipient_id <> '" + teacher + "' or kind <> 'OPERATOR_NOTICE')");
        try {
            assertThatThrownBy(() -> writer.write(operator, note)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table notification drop constraint fail_operator_delivery");
        }
        assertThat(notices("OPERATOR_NOTICE")).isZero();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='OPERATOR_NOTICE'")).isZero();
        assertThat(count("select count(*) from audit_event where target_id=? and action='SEND_OPERATOR_NOTICE'")).isZero();
        writer.write(operator, note);
        assertThat(notices("OPERATOR_NOTICE")).isEqualTo(2);
    }

    /** 같은 시각에 발행된 안내도 한 번씩만 보이고 다른 수신자의 사본과 메모는 제외한다. */
    @Test
    void pagesOnlyOriginalRecipientsNotMemos() throws Exception {
        send("notices", "caseId", id, "첫 안내").andExpect(status().isCreated());
        send("notices", "caseId", id, "두 번째 안내").andExpect(status().isCreated());
        send("internal-memos", "caseId", id, MEMO).andExpect(status().isCreated());
        db.update("""
                update progress_event set occurred_at=date_trunc('day',now())
                where case_id=? and event_type='OPERATOR_NOTICE'
                """, id);
        var params = "caseId=" + id + "&size=1";
        var first = read(ownerToken, params).andExpect(status().isOk()).andReturn().getResponse();
        var cursor = json.readTree(first.getContentAsString()).get("nextCursor").asString();
        var second = read(ownerToken, params + "&cursor=" + cursor).andExpect(jsonPath("$.nextCursor").isEmpty())
                .andReturn().getResponse();
        assertThat(json.readTree(second.getContentAsString()).get("items").get(0).get("id").asString())
                .isNotEqualTo(cursor);
        db.update("""
                update progress_event set details=details || '{"recipients":[]}'::jsonb
                where case_id=? and event_type='OPERATOR_NOTICE'
                """, id);
        read(ownerToken, "caseId=" + id).andExpect(jsonPath("$.items").isEmpty());
    }

    /** 매번 새 요청 번호를 만들어 독립된 기록을 작성한다. */
    private ResultActions send(String path, String target, UUID value, String message) throws Exception {
        return write(operatorToken, path, Map.of("requestId", UUID.randomUUID(), target, value, "message", message));
    }

    /** 대상과 본문 이외의 값은 테스트 전용 로그인에서 얻는다. */
    private ResultActions write(String token, String path, Map<String, ?> input) throws Exception {
        return mvc.perform(post(ROOT + "admin/" + path).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input)));
    }

    /** 알림 이동과 회원 안내 조회를 구분한다. */
    private ResultActions openNotification(String token, UUID notification) throws Exception {
        return mvc.perform(post(ROOT + "notifications/" + notification + "/read").header("Authorization", token));
    }

    /** 회원용 안내 API에 요청을 보낸다. */
    private ResultActions read(String token, String params) throws Exception {
        return mvc.perform(get(ROOT + "operator-notices?" + params).header("Authorization", token));
    }

    /** 운영자 상세 열람에서만 보이는 이력을 검증한다. */
    private tools.jackson.databind.JsonNode adminDetail(String path, UUID target) throws Exception {
        var reply = mvc.perform(get(ROOT + "admin/" + path + "/" + target).header("Authorization", operatorToken))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(reply.getContentAsByteArray());
    }
}
