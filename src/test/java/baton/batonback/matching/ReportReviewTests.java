package baton.batonback.matching;

import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.domain.Review.Action;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 신고 접수부터 처리, 정지 해제 및 열람 제한까지 실제 PostgreSQL과 Redis로 검증한다. */
class ReportReviewTests extends SanctionSupport {

    private static final String ROOT = "/api/v1/admin/reports";
    @Autowired private HiringDecisions hiringDecisions;

    /** 신고자에게는 결과 문구만, 운영자에게는 근거와 제출 시점의 사본도 제공한다. */
    @Test
    void separatesReporterReplyAndOperatorEvidence() throws Exception {
        var report = submit(owner);
        var path = ROOT + "/" + report;
        var auth = bearer(operator.id());
        var token = bearer(owner.id());
        mvc.perform(get(ROOT).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get(ROOT).header("Authorization", auth)).andExpect(status().isOk());
        var detail = mvc.perform(get(path).header("Authorization", auth)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(detail).contains("reportedSnapshot", "payMin", "MATCHED").doesNotContain(teacher.toString());
        assertThat(json.readTree(detail).get("caseId").asString()).isEqualTo(id.toString());
        var receipt = json.readTree(detail).get("reportNo").asString();
        mvc.perform(post(path + "/review").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}")).andExpect(status().isOk());
        var body = """
                {"version":1,"action":"WARNING","resolution":"판단 근거","reporterReply":"검토 완료","internalNote":"내부 메모"}
                """;
        mvc.perform(post(path + "/resolve").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post(path + "/resolve").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        var result = "/api/v1/reports/" + receipt;
        var reply = mvc.perform(get(result).header("Authorization", token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(reply).contains("검토 완료").doesNotContain("판단 근거", "내부 메모", "WARNING", "reportedSnapshot", "caseId", id.toString());
        mvc.perform(get(result).header("Authorization", bearer(teacher))).andExpect(status().isNotFound());
        assertThat(db.queryForObject("""
                select count(*) from notification where recipient_id=? and report_id is null and kind='ACCOUNT_WARNING'
                """, Integer.class, teacher)).isOne();
        assertThat(state(teacher)).isEqualTo("ACTIVE");
        assertThat(searchStatus()).isEqualTo("SEARCHING");
    }

    /** 주의와 조치 없음은 제재를 만들지 않는다. */
    @Test
    void noticeAndNoActionAreNotSanctions() {
        resolve(owner, Action.NONE);
        resolve(owner, Action.NOTICE);
        assertThat(db.queryForObject("select count(*) from account_sanction where account_id=?", Integer.class, teacher))
                .isZero();
        assertThat(count("select count(*) from match_case where id=? and state='INTERVIEWING'")).isOne();
    }

    /** 같은 버전에서 두 명이 검토하거나 같은 담당자가 두 번 결정해도 한 쪽만 성공한다. */
    @Test
    void oneOperatorAndOneDecision() throws Exception {
        var report = submit(owner);
        var another = new CurrentUser(member("OPERATOR"), "OPERATOR");
        assertThat(race(() -> review.start(operator, report, 0), () -> review.start(another, report, 0)))
                .containsExactlyInAnyOrder(true, false);
        var handler = db.queryForObject("select handled_by from abuse_report where id=?", UUID.class, report);
        var assigned = handler.equals(operator.id()) ? operator : another;
        var other = handler.equals(operator.id()) ? another : operator;
        assertThatThrownBy(() -> review.resolve(other, report, 1, decision(Action.WARNING)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(CommonErrorCode.AUTH_FORBIDDEN));
        Runnable submit = () -> review.resolve(assigned, report, 1, decision(Action.WARNING));
        assertThat(race(submit, submit)).containsExactlyInAnyOrder(true, false);
        assertThat(db.queryForObject("select count(*) from account_sanction where report_id=?", Integer.class, report))
                .isOne();
    }

    /** 진행 중인 다른 정지가 있으면 해제해도 로그인할 수 없다. */
    @Test
    void overlappingSuspensionsAndLogin() throws Exception {
        agreed();
        var grant = service.login(address(teacher), PASSWORD, Mode.APP);
        var first = resolve(owner, Action.SUSPEND_7);
        var second = resolve(owner, Action.SUSPEND_INDEFINITE);
        assertThat(state(teacher)).isEqualTo("SUSPENDED");
        assertThat(searchStatus()).isEqualTo("PAUSED");
        assertThat(active()).isZero();
        assertThat(notices("INTERVIEW_CANCELLED")).isOne();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + grant.access()))
                .andExpect(status().isForbidden());
        suspended(() -> service.refresh(grant.refresh(), true));
        suspended(() -> service.login(address(teacher), PASSWORD, Mode.APP));
        review.revoke(operator, first, "첫 번째 조치 정정");
        suspended(() -> service.verify(grant.access(), true));
        review.revoke(operator, second, "나머지 사유 소멸");
        assertThat(service.verify(grant.access(), true).id()).isEqualTo(teacher);
        assertThat(state(teacher)).isEqualTo("ACTIVE");
        assertThat(searchStatus()).isEqualTo("PAUSED");
        assertThat(active()).isZero();
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
    }

    /** 재발급이 먼저 성공하더라도 정지가 커밋되면 새 토큰과 원래 기기를 모두 거절한다. */
    @Test
    void concurrentRefreshCannotBypassSuspension() throws Exception {
        var grant = service.login(address(teacher), PASSWORD, Mode.APP);
        var report = submit(owner);
        review.start(operator, report, 0);
        var access = new java.util.concurrent.atomic.AtomicReference<>(grant.access());
        race(() -> review.resolve(operator, report, 1, decision(Action.SUSPEND_7)), () -> {
            try {
                access.set(service.refresh(grant.refresh(), true).access());
            } catch (BusinessException denied) {
                assertThat(denied.errorCode()).isEqualTo(AccountErrorCode.ACCOUNT_SUSPENDED);
            }
        });
        suspended(() -> service.verify(access.get(), true));
    }

    /** 계정이 정지된 경우에는 인증 실패와 구분되는 오류를 반환한다. */
    private void suspended(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.errorCode()).isEqualTo(AccountErrorCode.ACCOUNT_SUSPENDED));
    }

    /** 마지막 기간제 정지가 끝난 시점부터 유효한 기기의 접근을 허용한다. */
    @Test
    void expiryDoesNotResumeRecruitment() {
        var grant = service.login(address(owner.id()), PASSWORD, Mode.APP);
        var other = open();
        var report = resolve(instructor(), Action.SUSPEND_30);
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.PAUSED);
        assertThat(jobs.detail(owner, other).status()).isEqualTo(JobStatus.PAUSED);
        assertThat(db.queryForObject("""
                select ends_at=starts_at+interval '30 days' from account_sanction where report_id=?
                """, Boolean.class, report)).isTrue();
        db.update("update account_sanction set starts_at=now()-interval '30 days', ends_at=now() where report_id=?", report);
        assertThat(service.refresh(grant.refresh(), true).user().id()).isEqualTo(owner.id());
        assertThat(state(owner.id())).isEqualTo("ACTIVE");
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.PAUSED);
    }

    /** 트랜잭션 실패 시 신고 처리와 강사 상태, 동의, 발송 대상까지 전부 되돌아간다. */
    @Test
    void rollbackRestoresWaitingReportAndInterview() {
        agreed();
        var report = submit(owner);
        review.start(operator, report, 0);
        tx.executeWithoutResult(status -> {
            review.resolve(operator, report, 1, decision(Action.SUSPEND_INDEFINITE));
            assertThat(active()).isZero();
            status.setRollbackOnly();
        });
        assertThat(active()).isEqualTo(2);
        assertThat(state(teacher)).isEqualTo("ACTIVE");
        assertThat(searchStatus()).isEqualTo("SEARCHING");
        assertThat(db.queryForObject("select status from abuse_report where id=?", String.class, report))
                .isEqualTo("REVIEWING");
        assertThat(notices("INTERVIEW_CANCELLED")).isZero();
        assertThat(db.queryForObject("select count(*) from notification where report_id=?", Integer.class, report)).isZero();
    }

    /** 정지를 먼저 저장한 트랜잭션이 프로필을 잡고 있을 때 기한 작업이 기다린 뒤 새 상태를 확인한다. */
    @Test
    void deadlineWaitsForSuspensionCommit() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        db.update("update match_case set hiring_confirm_due_at=now()-interval '1 second' where id=?", id);
        var report = submit(owner);
        review.start(operator, report, 0);
        var changed = new java.util.concurrent.CountDownLatch(1);
        var checking = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var suspension = pool.submit(() -> tx.executeWithoutResult(status -> {
                review.resolve(operator, report, 1, decision(Action.SUSPEND_7));
                changed.countDown();
                await(checking);
            }));
            var deadline = pool.submit(() -> {
                await(changed);
                checking.countDown();
                deadlines.check(id);
            });
            suspension.get(15, java.util.concurrent.TimeUnit.SECONDS);
            deadline.get(15, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(notices("HIRING_CONFIRMED")).isZero();
        assertThat(count("select count(*) from match_case where id=? and hiring_outcome='UNDER_REVIEW'")).isOne();
    }

    /** 시간 제한을 두어 상대 요청이 실패해도 무기한 대기하지 않는다. */
    private void await(java.util.concurrent.CountDownLatch gate) {
        try {
            assertThat(gate.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }

    /** 정지된 동안 기한이 지나거나 계정이 풀려도 운영자가 확인할 때까지 확정하지 않는다. */
    @Test
    void hiringRequiresOperatorInsteadOfFabricatedDispute() {
        held();
        reports.report(owner, id, hire(false));
        var report = resolve(owner, Action.SUSPEND_7);
        db.update("update match_case set hiring_confirm_due_at=now()-interval '1 second' where id=?", id);
        review.revoke(operator, report, "조기 정정");
        deadlines.check(id);
        assertThat(count("""
                select count(*) from match_case where id=? and hiring_outcome='UNDER_REVIEW'
                  and hiring_disputed_at is null and hiring_confirmed_at is null
                """)).isOne();
        assertThat(hiring.disputes(operator, null, 50).items()).anyMatch(row -> row.id().equals(id));
        hiringDecisions.resolve(operator, id, new Hiring.Resolution(Hiring.Outcome.HIRED, "당사자 확인 완료"));
        assertThat(count("select count(*) from match_case where id=? and close_reason='HIRED'")).isOne();
        assertThat(active()).isZero();
    }

    /** 강사가 먼저 정지되고 그 뒤 원장이 채용을 기록해도 무응답 확인 요청을 만들지 않는다. */
    @Test
    void lateReportAfterSuspension() {
        held();
        resolve(owner, Action.SUSPEND_30);
        reports.report(owner, id, hire(false));
        assertThat(notices("HIRING_CONFIRM_REQUEST")).isZero();
        assertThat(notices("HIRING_REVIEW_REQUIRED")).isOne();
        assertThat(count("select count(*) from match_case where id=? and hiring_outcome='UNDER_REVIEW'")).isOne();
    }
}
