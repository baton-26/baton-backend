package baton.batonback.matching;

import baton.batonback.job.domain.JobStatus;
import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.matching.application.query.HiringResult.Status;
import baton.batonback.matching.domain.matchcase.Hiring.Answer;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.Hiring.Report;
import baton.batonback.matching.domain.matchcase.Hiring.Resolution;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.BusinessException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 채용 확인과 기한, 이의 접수·운영자 결정이 충돌할 때의 최종 결과를 PostgreSQL에서 검증한다. */
class HiringDecisionTests extends HiringSupport {

    private static final String DISPUTES = "/api/v1/admin/hiring-disputes";
    private static final String GROUNDS = "양쪽에 실제 근무 사실 확인";
    @Autowired private HiringDecisions decisionsOnHiring;
    @Autowired private PrivateInformation privateInformation;

    /** 강사 본인의 채용 확인 API를 호출한다. */
    private ResultActions answer(UUID actor, Answer answer) throws Exception {
        return decision(actor, "hiring-response", "{\"answer\":\"" + answer + "\"}");
    }

    /** 운영자 심사 요청을 실제 보안 필터로 전달한다. */
    private ResultActions resolve(UUID actor, boolean checked, String outcome, String grounds) throws Exception {
        return mvc.perform(post(DISPUTES + "/" + id + "/resolve").header("Authorization", bearer(actor))
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"bothChecked":%s,"outcome":"%s","grounds":"%s"}
                        """.formatted(checked, outcome, grounds)));
    }

    /** 확정 시각이 기록되기 전에 기한 점검이 늦어진 상태를 만든다. */
    private void overdue() {
        db.update("""
                update match_case set result_reported_at=now()-interval '3 days',
                    hiring_confirm_due_at=now()-interval '1 day' where id=?
                """, id);
    }

    /** 모집도 종료한 상태에서 이의를 접수한다. */
    private void dispute() {
        held();
        reports.report(owner, id, hire(true));
        decisionsOnHiring.respond(instructor(), id, Answer.DISPUTE);
    }

    /** 이의 목록의 조회는 이력을 만들지 않으며 강사·원장의 접근을 거부한다. */
    @Test
    void onlyInstructorCanRespondAndOnlyOperatorsCanReview() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        answer(owner.id(), Answer.DISPUTE).andExpect(status().isForbidden());
        answer(member("INSTRUCTOR"), Answer.DISPUTE).andExpect(status().isNotFound());
        var operator = member("OPERATOR");
        answer(operator, Answer.CONFIRM).andExpect(status().isForbidden());
        for (int i = 0; i < 2; i++) {
            answer(teacher, Answer.DISPUTE).andExpect(status().isOk())
                    .andExpect(jsonPath("$.jobRequestId").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.status").value("UNDER_REVIEW"));
            mvc.perform(get(DISPUTES).header("Authorization", bearer(operator)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());
        }
        var operatorUser = new CurrentUser(operator, "OPERATOR");
        assertThat(hiring.disputes(operatorUser, null, 50).items()).anyMatch(entry -> entry.id().equals(id));
        mvc.perform(get(DISPUTES).header("Authorization", bearer(owner.id()))).andExpect(status().isForbidden());
        mvc.perform(get(DISPUTES + "?size=51").header("Authorization", bearer(operator))).andExpect(status().isBadRequest());
        assertThat(notices("HIRING_DISPUTED")).isOne();
        assertThat(count("""
                select count(*) from match_case where id=? and state='INTERVIEWING'
                  and hiring_disputed_at is not null and hiring_dispute_reviewed_at is null
                """)).isOne();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='HIRING_DISPUTED'"))
                .isEqualTo(2);
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        overdue();
        sweep.run();
        assertThat(hiring.detail(owner, id).summary().status()).isEqualTo(Status.UNDER_REVIEW);
        assertThatThrownBy(() -> reports.report(owner, id, hire(false))).isInstanceOf(BusinessException.class);
    }

    /** 확인 즉시 종료하고 동의는 유지한다. 중복 확인은 한 번만 저장한다. */
    @Test
    void confirmedHireKeepsConsentAndClosesOnlyOnce() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        for (int retry = 0; retry < 2; retry++) {
            answer(teacher, Answer.CONFIRM).andExpect(status().isOk())
                    .andExpect(jsonPath("$.jobRequestId").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.status").value("HIRED")).andExpect(jsonPath("$.confirmedAt").exists());
        }
        assertThat(active()).isEqualTo(2);
        assertThat(notices("HIRING_CONFIRMED")).isOne();
        read(owner.id(), "/counterpart").andExpect(status().isOk());
        read(teacher, "/counterpart").andExpect(status().isOk());
        answer(teacher, Answer.DISPUTE).andExpect(status().isConflict());
        assertThat(batch.fill(job)).isZero();
        assertThat(count("select count(*) from match_case where id=? and state='CLOSED' and close_reason='HIRED'")).isOne();
        contacts.change(instructor(), 2, NAME, "01000000007");
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        result(teacher).andExpect(jsonPath("$.status").value("HIRED"));
    }

    /** 늦게 도착한 이의는 거절하고 원래 기한에 자동 확정한 결과를 실제로 커밋한다. */
    @Test
    void lateDisputeCommitsExpiryEvenThoughApiReturnsConflict() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        overdue();
        var before = hiring.detail(instructor(), id).summary();
        assertThat(before.status()).isEqualTo(Status.HIRED);
        assertThat(before.confirmDueAt()).isNull();
        assertThat(hiring.list(owner, null, 10).items()).singleElement()
                .satisfies(item -> assertThat(item.summary()).isEqualTo(before));
        assertThat(count("select count(*) from match_case where id=? and hiring_confirmed_at is null")).isOne();
        answer(teacher, Answer.DISPUTE).andExpect(status().isConflict());
        assertThat(count("""
                select count(*) from match_case where id=? and closed_at=hiring_confirm_due_at
                    and hiring_confirmed_at=hiring_confirm_due_at and hiring_disputed_at is null
                """)).isOne();
        assertThat(hiring.detail(owner, id).summary()).isEqualTo(before);
        assertThat(active()).isEqualTo(2);
    }

    /** 정기 작업만으로도 확정하며 같은 매칭을 두 번 점검해도 한 번만 알린다. */
    @Test
    void expirySweepFinalizesOnce() {
        held();
        reports.report(owner, id, hire(false));
        overdue();
        sweep.run();
        sweep.run();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='HIRING_AUTO_CONFIRMED'"))
                .isOne();
        assertThat(notices("HIRING_CONFIRMED")).isEqualTo(2);
        assertThat(active()).isEqualTo(2);
    }

    /** 기한을 지난 강사 확인과 점검이 동시에 오면 자동 확정은 한 번이다. */
    @Test
    void expiryAndResponseShareOneLock() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        overdue();
        assertThat(race(() -> decisionsOnHiring.respond(instructor(), id, Answer.CONFIRM), () -> deadlines.check(id)))
                .containsOnly(true);
        assertThat(count("select count(*) from audit_event where target_id=? and action='CONFIRM_HIRING'")).isOne();
        assertThat(count("select count(*) from match_case where id=? and hiring_confirmed_at=hiring_confirm_due_at")).isOne();
    }

    /** 운영자 두 명이 서로 다른 결정을 내리면 한 건만 저장한다. */
    @Test
    void competingOperatorDecisionsNeverReopenTheJobOrConsent() throws Exception {
        dispute();
        var left = new CurrentUser(member("OPERATOR"), "OPERATOR");
        var right = new CurrentUser(member("OPERATOR"), "OPERATOR");
        assertThat(race(() -> decisionsOnHiring.resolve(left, id, new Resolution(Outcome.HIRED, GROUNDS)),
                () -> decisionsOnHiring.resolve(right, id, new Resolution(Outcome.NOT_HIRED, "실제 채용 없음"))))
                .containsExactlyInAnyOrder(true, false);
        assertThat(active()).isZero();
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
        assertThat(notices("HIRING_DISPUTE_RESOLVED")).isEqualTo(2);
        assertThat(count("select count(*) from audit_event where target_id=? and action='RESOLVE_HIRING'")).isOne();
    }

    /** 운영자가 채용을 인정하더라도 종료한 동의·모집은 부활하지 않는다. */
    @Test
    void resolutionRequiresGroundsAndDoesNotDiscloseThem() throws Exception {
        dispute();
        var operator = member("OPERATOR");
        resolve(teacher, true, "HIRED", GROUNDS).andExpect(status().isForbidden());
        resolve(operator, false, "HIRED", GROUNDS).andExpect(status().isBadRequest());
        resolve(operator, true, "HIRED", " ").andExpect(status().isBadRequest());
        resolve(operator, true, "UNDECIDED", GROUNDS).andExpect(status().isBadRequest());
        for (int retry = 0; retry < 2; retry++) {
            resolve(operator, true, "HIRED", GROUNDS).andExpect(status().isOk())
                    .andExpect(jsonPath("$.jobRequestId").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.status").value("HIRED")).andExpect(jsonPath("$.grounds").doesNotExist());
        }
        assertThat(count("""
                select count(*) from progress_event where case_id=? and event_type='HIRING_DISPUTE_RESOLVED'
                  and visibility='OPERATOR_ONLY' and actor_id is not null
                  and details->>'outcome'='HIRED' and details->>'grounds'='양쪽에 실제 근무 사실 확인'
                """)).isOne();
        resolve(operator, true, "HIRED", "다른 근거").andExpect(status().isConflict());
        assertThat(hiring.disputes(new CurrentUser(operator, "OPERATOR"), null, 50).items())
                .noneMatch(entry -> entry.id().equals(id));
        assertThat(active()).isZero();
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        assertThat(notices("HIRING_DISPUTE_RESOLVED")).isEqualTo(2);
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
    }

    /** 운영자 미채용 결정에는 확정 시각이 없고, 강사가 다시 답할 수 없다. */
    @Test
    void negativeDecisionDoesNotSetConfirmationTime() throws Exception {
        dispute();
        resolve(member("OPERATOR"), true, "NOT_HIRED", "채용 사실 없음").andExpect(status().isOk());
        result(teacher).andExpect(jsonPath("$.status").value("NOT_HIRED"))
                .andExpect(jsonPath("$.confirmedAt").doesNotExist());
        answer(teacher, Answer.CONFIRM).andExpect(status().isConflict());
        assertThat(count("""
                select count(*) from match_case where id=? and hiring_dispute_reviewed_at is not null
                    and hiring_confirmed_at is null and close_reason='NOT_HIRED'
                """)).isOne();
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
    }

    /** 미채용 최초 보고에 대해서는 강사가 확인하거나 이의 처리할 수 없다. */
    @Test
    void noResponseForNegativeReport() throws Exception {
        held();
        reports.report(owner, id, new Report(Outcome.NOT_HIRED, false, null, null));
        answer(teacher, Answer.DISPUTE).andExpect(status().isConflict());
        answer(teacher, Answer.CONFIRM).andExpect(status().isConflict());
    }

    /** 운영자 감사가 실패하면 미처리 상태와 알림도 함께 복원한다. */
    @Test
    void failedResolutionAuditLeavesDisputePending() {
        dispute();
        var operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
        db.execute("alter table audit_event add constraint fail_resolution check (target_id <> '" + id
                + "' or action <> 'RESOLVE_HIRING')");
        try {
            assertThatThrownBy(() -> decisionsOnHiring.resolve(operator, id, new Resolution(Outcome.HIRED, GROUNDS)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table audit_event drop constraint fail_resolution");
        }
        assertThat(hiring.detail(instructor(), id).summary().status()).isEqualTo(Status.UNDER_REVIEW);
        assertThat(notices("HIRING_DISPUTE_RESOLVED")).isZero();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='HIRING_DISPUTE_RESOLVED'"))
                .isZero();
    }

    /** 이의 접수 안내에 실패하면 동의도 양쪽 모두 활성 상태로 돌아간다. */
    @Test
    void failedNotificationRollsBackDispute() {
        held();
        reports.report(owner, id, hire(false));
        db.execute("alter table notification add constraint fail_dispute check (case_id <> '" + id
                + "' or kind <> 'HIRING_DISPUTED')");
        try {
            assertThatThrownBy(() -> decisionsOnHiring.respond(instructor(), id, Answer.DISPUTE))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table notification drop constraint fail_dispute");
        }
        assertThat(hiring.detail(instructor(), id).summary().status()).isEqualTo(Status.AWAITING_CONFIRMATION);
        assertThat(active()).isEqualTo(2);
    }

    /** 확정 채용은 그대로 유지하되 학원 제외를 해제해도 기존 공개 동의가 되살아나면 안 된다. */
    @Test
    void removingExclusionAfterHireDoesNotReviveConsent() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        decisionsOnHiring.respond(instructor(), id, Answer.CONFIRM);
        var exclusion = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        profiles.remove(instructor(), exclusion.id());
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        assertThat(active()).isZero();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='ACADEMY_EXCLUDED'"))
                .isEqualTo(2);
        assertThat(hiring.detail(owner, id).summary().status()).isEqualTo(Status.HIRED);
    }

    /** 열람이 먼저였다면 이의 커밋 뒤의 다음 열람부터, 이의가 먼저였다면 즉시 거부한다. */
    @Test
    void disputeAndReadUseTheSameMatchLock() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        var actions = race(() -> {
            try {
                privateInformation.read(owner, id);
            } catch (BusinessException hidden) {
                assertThat(hidden.errorCode()).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND);
            }
        }, () -> decisionsOnHiring.respond(instructor(), id, Answer.DISPUTE));
        assertThat(actions.getLast()).isTrue();
        assertThat(active()).isZero();
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        assertThat(hiring.detail(instructor(), id).summary().status()).isEqualTo(Status.UNDER_REVIEW);
    }

    /** 강사 확인과 이의가 동시에 오면 먼저 처리한 쪽의 공개 상태와 결과만 보존한다. */
    @Test
    void opposingAnswersShareOneDecision() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        var actions = race(() -> decisionsOnHiring.respond(instructor(), id, Answer.CONFIRM),
                () -> decisionsOnHiring.respond(instructor(), id, Answer.DISPUTE));
        assertThat(actions).containsExactlyInAnyOrder(true, false);
        boolean hired = actions.getFirst();
        assertThat(hiring.detail(owner, id).summary().status()).isEqualTo(hired ? Status.HIRED : Status.UNDER_REVIEW);
        assertThat(active()).isEqualTo(hired ? 2 : 0);
        assertThat(notices("HIRING_CONFIRMED") + notices("HIRING_DISPUTED")).isOne();
    }
}
