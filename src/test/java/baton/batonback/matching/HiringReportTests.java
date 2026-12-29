package baton.batonback.matching;

import baton.batonback.job.domain.JobStatus;
import baton.batonback.matching.application.query.HiringResult.Status;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.Hiring.Report;
import baton.batonback.shared.BusinessException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 모집과 면접에서 보고 권한·기한·원자성·결과 비공개 범위를 확인한다. */
class HiringReportTests extends HiringSupport {

    private static final String RESULT = "hiring-result";
    private static final Report WAIT = new Report(Outcome.UNDECIDED, false, null, null);
    private static final Report NO = new Report(Outcome.NOT_HIRED, false, null, null);

    /** 진행 기록이 없는 건과 다른 원장, 강사, 잘못된 상태를 막는다. */
    @Test
    void requiresAttendanceAndAuthorizedReporter() throws Exception {
        var body = json.writeValueAsString(NO);
        decision(owner.id(), RESULT, body).andExpect(status().isConflict());
        result(teacher).andExpect(status().isNotFound());
        held();
        decision(teacher, RESULT, body).andExpect(status().isForbidden());
        decision(member("OWNER"), RESULT, body).andExpect(status().isNotFound());
        decision(owner.id(), RESULT, "{\"outcome\":\"HIRED\"}").andExpect(status().isBadRequest());
        decision(owner.id(), RESULT, "{\"outcome\":\"UNDER_REVIEW\"}").andExpect(status().isBadRequest());
        result(member("INSTRUCTOR")).andExpect(status().isNotFound());
        result(teacher).andExpect(jsonPath("$.status").value("PENDING"));
    }

    /** 안내 기한과 무응답 결과가 보이지만 보고자·연락처는 반환되지 않는다. */
    @Test
    void pendingHireKeepsJobOpenAndHasOneDeadline() throws Exception {
        held();
        var body = json.writeValueAsString(hire(false));
        decision(owner.id(), RESULT, body).andExpect(status().isOk())
                .andExpect(jsonPath("$.jobRequestId").value(job.toString()));
        var first = hiring.detail(instructor(), id).summary();
        decision(owner.id(), RESULT, body).andExpect(status().isOk());
        assertThat(first).isEqualTo(hiring.detail(owner, id).summary());
        assertThat(first.status()).isEqualTo(Status.AWAITING_CONFIRMATION);
        assertThat(first.confirmedAt()).isNull();
        assertThat(first.message()).contains("답하지 않으면");
        assertThat(count("""
                select count(*) from match_case where id=? and state='INTERVIEWING'
                  and hiring_confirm_due_at=result_reported_at+interval '48 hours'
                """)).isOne();
        assertThat(notices("HIRING_CONFIRM_REQUEST")).isOne();
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.OPEN);
        result(teacher).andExpect(status().isOk()).andExpect(jsonPath("$.confirmDueAt").exists())
                .andExpect(jsonPath("$.reportedBy").doesNotExist()).andExpect(jsonPath("$.phone").doesNotExist());
        read(teacher, "/counterpart").andExpect(status().isOk());
        assertThatThrownBy(() -> reports.report(owner, id, hire(true))).isInstanceOf(BusinessException.class);
    }

    /** 동일한 모집 종료 요청을 동시에 재전송해도 이전 버전으로 재종료하지 않는다. */
    @Test
    void concurrentReportsOnlyCloseOnceAndKeepOtherMatches() throws Exception {
        held();
        var another = searching(29000L);
        assertThat(batch.fill(job)).isOne();
        var request = hire(true);
        assertThat(race(() -> reports.report(owner, id, request), () -> reports.report(owner, id, request)))
                .containsOnly(true);
        assertThat(notices("HIRING_CONFIRM_REQUEST")).isOne();
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
        assertThat(db.queryForObject("select count(*) from job_event where job_request_id=? and event_type='CLOSED'",
                Integer.class, job)).isOne();
        assertThat(db.queryForObject("select state from match_case where job_request_id=? and instructor_id=?",
                String.class, job, another)).isEqualTo("RESPONDING");
    }

    /** 공고 버전이 다르면 먼저 저장한 보고·이력도 남지 않는다. */
    @Test
    void staleJobVersionRollsBackReport() {
        held();
        var stale = new Report(Outcome.HIRED, true, 0L, null);
        assertThatThrownBy(() -> reports.report(owner, id, stale)).isInstanceOf(BusinessException.class);
        assertThat(hiring.detail(owner, id).summary().status()).isEqualTo(Status.PENDING);
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='HIRING_REPORTED'")).isZero();
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.OPEN);
    }

    /** 알림이 실패하면 모집과 이력, 보고·감사까지 되돌린다. */
    @Test
    void failedNoticeAlsoRestoresRecruitment() {
        held();
        var request = hire(true);
        db.execute("alter table notification add constraint fail_hire check (case_id <> '" + id
                + "' or kind <> 'HIRING_CONFIRM_REQUEST')");
        try {
            assertThatThrownBy(() -> reports.report(owner, id, request)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table notification drop constraint fail_hire");
        }
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.OPEN);
        assertThat(hiring.detail(owner, id).summary().status()).isEqualTo(Status.PENDING);
        assertThat(count("select count(*) from audit_event where target_id=? and action='REPORT_HIRING'")).isZero();
    }

    /** 미채용은 해당 조합만 끝내며 목록에서 결과를 계속 확인할 수 있다. */
    @Test
    void notHiredEndsConsentAndCannotBeOverwritten() throws Exception {
        held();
        assertThat(reports.report(owner, id, NO).summary().status()).isEqualTo(Status.NOT_HIRED);
        reports.report(owner, id, NO);
        assertThat(active()).isZero();
        assertThat(notices("NOT_HIRED")).isOne();
        assertThat(notices("HIRING_CONFIRM_REQUEST")).isZero();
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/interviews/hiring-results").header("Authorization", bearer(teacher)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].status").value("NOT_HIRED"));
        assertThatThrownBy(() -> reports.report(owner, id, hire(false))).isInstanceOf(BusinessException.class);
        assertThat(batch.fill(job)).isZero();
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.OPEN);
    }

    /** 대리 보고자는 감사에 남지만 원장 대신 모집 종료를 선택하지 못한다. */
    @Test
    void operatorCannotCloseTheJob() throws Exception {
        held();
        var operator = member("OPERATOR");
        admin(operator, RESULT, json.writeValueAsString(hire(true))).andExpect(status().isForbidden());
        admin(operator, RESULT, json.writeValueAsString(WAIT)).andExpect(status().isOk())
                .andExpect(jsonPath("$.jobRequestId").doesNotHaveJsonPath());
        result(owner.id()).andExpect(jsonPath("$.jobRequestId").value(job.toString()));
        assertThat(db.queryForObject("select result_reported_by from match_case where id=?", UUID.class, id))
                .isEqualTo(operator);
        assertThat(count("select count(*) from audit_event where target_id=? and action='REPORT_HIRING'")).isOne();
    }

    /** 결정 전 상태를 3일간 유지한 경우에만 한 번 알리고 변경 사유는 내부에만 남긴다. */
    @Test
    void oneReminderAndPrivateHistory() throws Exception {
        held();
        reports.report(owner, id, WAIT);
        db.update("update match_case set result_reported_at=now()-interval '71 hours' where id=?", id);
        sweep.run();
        assertThat(notices("RESULT_RECORD_REQUEST")).isZero();
        db.update("update match_case set result_reported_at=now()-interval '72 hours' where id=?", id);
        sweep.run();
        sweep.run();
        assertThat(notices("RESULT_RECORD_REQUEST")).isOne();
        assertThatThrownBy(() -> reports.report(owner, id, NO)).isInstanceOf(BusinessException.class);
        var revised = new Report(Outcome.NOT_HIRED, false, null, "내부 확인 완료");
        reports.report(owner, id, revised);
        assertThat(count("""
                select count(*) from progress_event where case_id=? and event_type='HIRING_REPORTED'
                and details->>'previous'='UNDECIDED' and details->'report'->>'outcome'='NOT_HIRED'
                and details->'report'->>'reason'='내부 확인 완료' and visibility='OPERATOR_ONLY'
                """)).isOne();
        result(teacher).andExpect(jsonPath("$.status").value("NOT_HIRED")).andExpect(jsonPath("$.reason").doesNotExist());
    }

    /** 점검 후보 조회 뒤 결과가 바뀌어도 잠금 뒤에는 결정 전일 때만 한 번 안내한다. */
    @Test
    void concurrentReminderNeverChangesTheFinalResult() throws Exception {
        held();
        reports.report(owner, id, WAIT);
        db.update("update match_case set result_reported_at=now()-interval '4 days' where id=?", id);
        var revised = new Report(Outcome.HIRED, false, null, "결정 완료");
        assertThat(race(() -> deadlines.check(id), () -> reports.report(owner, id, revised))).containsOnly(true);
        int previous = notices("RESULT_RECORD_REQUEST");
        deadlines.check(id);
        assertThat(notices("RESULT_RECORD_REQUEST")).isEqualTo(previous).isLessThanOrEqualTo(1);
        assertThat(hiring.detail(owner, id).summary().status()).isEqualTo(Status.AWAITING_CONFIRMATION);
    }
}
