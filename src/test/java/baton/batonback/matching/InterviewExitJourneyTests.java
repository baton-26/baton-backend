package baton.batonback.matching;

import baton.batonback.job.domain.JobStatus;
import baton.batonback.safety.application.command.AccountBlocks;
import baton.batonback.safety.domain.Review;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 면접 확정 이후의 변경을 같은 매칭의 화면, 권한, 동의, 운영 업무에 걸쳐 검증한다. */
class InterviewExitJourneyTests extends SanctionSupport {

    @Autowired private AccountBlocks blocks;

    /** 협의 가능한 급여 변경 뒤에는 같은 면접이 유지되고 필수 요일이 달라진 뒤에만 취소된다. */
    @Test
    void twoRevisionsApplyOnlyTheirOwnImpact() throws Exception {
        var selected = agreed().selectedSlotId();
        var pay = edited("30000", "27000");
        var first = jobs.preview(owner, job, 1, pay).impact();
        assertThat(first.keep()).isOne();
        assertThat(first.cancel()).isZero();
        jobs.revise(owner, job, 1, pay, first.confirmation());
        mvc.perform(get("/api/v1/interviews/{id}", id).header("Authorization", bearer(teacher)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.selectedSlotId").value(selected.toString()));
        read(teacher, "/counterpart").andExpect(status().isOk());

        var weekday = edited("\"weekday\":2", "\"weekday\":3");
        var version = jobs.detail(owner, job).rowVersion();
        var second = jobs.preview(owner, job, version, weekday).impact();
        assertThat(second.cancel()).isOne();
        assertThat(second.keep()).isZero();
        assertThat(active()).isEqualTo(2);
        jobs.revise(owner, job, version, weekday, second.confirmation());

        assertClosed();
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        assertThat(notices("CONDITION_CHANGE_NOTICE")).isOne();
        assertThat(notices("INTERVIEW_CONDITION_CANCELLED")).isEqualTo(2);
        assertThat(batch.fill(job)).isZero();
    }

    /** 제외나 차단을 해제해도 과거에 승인한 면접과 양측의 연락처 공개는 복구되지 않는다. */
    @ParameterizedTest(name = "{0} 등록 후 해제")
    @ValueSource(strings = {"학원 제외", "회원 차단"})
    void reopeningAccessDoesNotRestoreTheOldInterview(String action) throws Exception {
        agreed();
        read(owner.id(), "/counterpart").andExpect(status().isOk());
        if ("학원 제외".equals(action)) {
            var exclusion = profiles.exclude(instructor(), "은하미술", "4719000000", null);
            assertClosed();
            profiles.remove(instructor(), exclusion.id());
        } else {
            var block = blocks.block(instructor(), id);
            assertClosed();
            blocks.unblock(instructor(), block.blockId());
        }
        assertClosed();
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        assertThat(db.queryForList("""
                select recipient_id from notification where case_id=? and kind='INTERVIEW_CANCELLED'
                """, UUID.class, id)).containsExactly(owner.id());
        assertThat(count("""
                select count(*) from notification where case_id=? and (kind like '%BLOCK%' or kind like '%EXCLUD%')
                """)).isZero();
    }

    /** 제재 해제로 다시 로그인할 수 있어도 기존 구직과 동의가 재개되지는 않는다. */
    @Test
    void suspensionStopsTheSessionAndRevocationLeavesTheInterviewClosed() throws Exception {
        agreed();
        String token = bearer(teacher);
        var report = resolve(owner, Review.Action.SUSPEND_7);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        assertClosed();
        review.revoke(operator, report, "운영자 재확인");
        assertThat(state(teacher)).isEqualTo("ACTIVE");
        assertThat(searchStatus()).isEqualTo("PAUSED");
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        assertClosed();
        assertThat(notices("INTERVIEW_CANCELLED")).isOne();
    }

    /** 한 기기에서 탈퇴하면 다른 기기의 기존 로그인과 상대방의 열람 권한이 함께 사라진다. */
    @Test
    void withdrawalClosesBothDevicesAndCounterpartAccess() throws Exception {
        agreed();
        var devices = List.of(bearer(teacher), bearer(teacher));
        mvc.perform(post("/api/v1/accounts/me/withdraw").header("Authorization", devices.getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("confirmed", true, "password", PASSWORD))))
                .andExpect(status().isNoContent());
        for (String token : devices) {
            mvc.perform(get("/api/v1/auth/me").header("Authorization", token)).andExpect(status().isUnauthorized());
        }
        assertThat(state(teacher)).isEqualTo("WITHDRAWN");
        assertThat(searchStatus()).isEqualTo("PAUSED");
        assertClosed();
        assertThat(notices("INTERVIEW_CANCELLED")).isOne();
    }

    /** 매칭과 면접을 함께 닫되 원장이 다른 강사를 찾을 공고는 유지한다. */
    private void assertClosed() throws Exception {
        assertThat(active()).isZero();
        assertThat(count("""
                select count(*) from match_case m join interview i on m.id=i.case_id
                where m.id=? and m.state='CLOSED' and i.state='CANCELLED'
                """)).isOne();
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.OPEN);
        read(owner.id(), "/status").andExpect(status().isNotFound());
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
    }

    /** 이의 접수는 기한을 지나도 운영자 업무로 남고 최종 판정 후에만 사라진다. */
    @ParameterizedTest(name = "채용 이의 최종 판정 = {0}")
    @ValueSource(strings = {"HIRED", "NOT_HIRED"})
    void disputeNeedsAnOperatorEvenAfterTheDeadline(String outcome) throws Exception {
        held();
        reports.report(owner, id, hire(true));
        assertThat(workItems().isEmpty()).isTrue();
        decision(teacher, "hiring-response", "{\"answer\":\"DISPUTE\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNDER_REVIEW"));
        assertThat(active()).isZero();

        // 기한 점검이 늦어지는 동안에도 강사가 제출한 이의는 유효하다.
        db.update("""
                update match_case set result_reported_at=now()-interval '3 days',
                    hiring_confirm_due_at=now()-interval '1 day' where id=?
                """, id);
        deadlines.check(id);
        result(owner.id()).andExpect(jsonPath("$.status").value("UNDER_REVIEW"));
        assertThat(notices("HIRING_CONFIRMED")).isZero();
        var tasks = workItems();
        assertThat(tasks.size()).isOne();
        assertThat(tasks.at("/0/id").asString()).isEqualTo(id.toString());
        assertThat(tasks.at("/0/destination").asString()).isEqualTo("HIRING_DISPUTES");

        mvc.perform(post("/api/v1/admin/hiring-disputes/{id}/resolve", id)
                        .header("Authorization", bearer(operator.id())).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("bothChecked", true,
                                "outcome", outcome, "grounds", "양측 확인 완료"))))
                .andExpect(status().isOk());
        assertThat(workItems().isEmpty()).isTrue();
        for (UUID member : List.of(owner.id(), teacher)) {
            result(member).andExpect(status().isOk()).andExpect(jsonPath("$.status").value(outcome));
            read(member, "/counterpart").andExpect(status().isNotFound());
        }
        assertThat(notices("HIRING_DISPUTE_RESOLVED")).isEqualTo(2);
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
    }

    /** 다른 업무와 섞이지 않게 운영자 통합 목록에서 현재 매칭 번호만 검색한다. */
    private JsonNode workItems() throws Exception {
        var response = mvc.perform(get("/api/v1/admin/work-items").param("type", "HIRING_DISPUTE")
                        .param("q", id.toString()).header("Authorization", bearer(operator.id())))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("items");
    }
}
