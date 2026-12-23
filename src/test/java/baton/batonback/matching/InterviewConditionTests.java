package baton.batonback.matching;

import baton.batonback.instructor.domain.Preferences;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.matching.application.query.InterviewResult.InstructorDetail;
import baton.batonback.matching.application.query.InterviewResult.OwnerDetail;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 조건 수정으로 인한 면접 처리와 열람 권한을 실제 추천부터 확인한다. */
class InterviewConditionTests extends HiringSupport {

    @Autowired private InterviewQuery interviews;
    @Autowired private PrivateInformation information;

    /** 공개 이후에도 필수 조건이 충돌하면 매칭과 양쪽 동의를 함께 종료한다. */
    @Test
    void cancelsConfirmedAndClosesBothConsents() throws Exception {
        agreed();
        var next = moved();
        var preview = jobs.preview(owner, job, 1, next);
        assertThat(preview.impact().cancel()).isOne();
        assertThat(active()).isEqualTo(2);
        jobs.revise(owner, job, 1, next, preview.impact().confirmation());
        assertCancelled();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='MATCH_CLOSED'"))
                .isEqualTo(2);
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        assertThat(batch.fill(job)).isZero();
    }

    /** 협의 가능한 급여 변경은 원래 후보와 동의를 유지하며 변경 전후는 상세에서 별도로 읽는다. */
    @Test
    void keepsAgreedScheduleAndCommunicatesBothDirections() throws Exception {
        var seen = agreed();
        var offer = edited("30000", "27000");
        var plan = jobs.preview(owner, job, 1, offer).impact();
        assertThat(plan.keep()).isOne();
        jobs.revise(owner, job, 1, offer, plan.confirmation());
        var detail = (InstructorDetail) interviews.detail(instructor(), id);
        assertThat(detail.summary().selectedSlotId()).isEqualTo(seen.selectedSlotId());
        assertThat(detail.job().payMax()).isEqualTo(30000);
        var change = detail.conditionChanges().getFirst();
        assertThat(change.before().job().payMax()).isEqualTo(30000);
        assertThat(change.after().job().payMax()).isEqualTo(27000);
        assertThat(json.writeValueAsString(detail)).doesNotContain(VENUE, ADDRESS, NAME, PHONE, "은하미술");
        var profile = profiles.get(instructor());
        var requested = conditions(33000);
        var check = profiles.preview(instructor(), 1, profile.updatedAt(), requested, null, null);
        profiles.save(instructor(), 1, profile.updatedAt(), requested, null, null, check.impact().confirmation());
        assertThat(active()).isEqualTo(2);
        assertThat(notices("CONDITION_CHANGE_NOTICE")).isEqualTo(2);
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='CONDITION_CHANGE_NOTICE'",
                UUID.class, id)).containsExactlyInAnyOrder(teacher, owner.id());
        var result = (OwnerDetail) interviews.detail(owner, id);
        assertThat(result.conditionChanges()).hasSize(2);
        assertThat(result.conditionChanges().getLast().after().instructor().minimumPay()).isEqualTo(33000);
        assertThat(count("select count(*) from match_round where case_id=?")).isOne();
        read(teacher, "/counterpart").andExpect(status().isOk());
        assertAnonymous();
    }

    /** 신규 추천은 공통 시간이 필요하지만 이미 조율 중이면 한쪽의 협의 의사를 따른다. */
    @Test
    void teacherCanNegotiateEvenWithNoOverlapThenMakeItRequired() {
        var profile = profiles.get(instructor());
        var form = json.writeValueAsString(profile.preferences()).replace("\"weekday\":2", "\"weekday\":3");
        var flexible = json.readValue(form.replace("\"schedule\":\"REQUIRED\"", "\"schedule\":\"NEGOTIABLE\""),
                Preferences.class);
        var first = profiles.preview(instructor(), 1, profile.updatedAt(), flexible, null, null);
        assertThat(first.impact().keep()).isOne();
        var saved = profiles.save(instructor(), 1, profile.updatedAt(), flexible, null, null, first.impact().confirmation());
        assertThat(notices("CONDITION_CHANGE_NOTICE")).isOne();
        var required = json.readValue(form, Preferences.class);
        var second = profiles.preview(instructor(), 2, saved.updatedAt(), required, null, null);
        assertThat(second.impact().cancel()).isOne();
        profiles.save(instructor(), 2, saved.updatedAt(), required, null, null, second.impact().confirmation());
        assertCancelled();
    }

    /** 시작 시각을 지난 확정 면접은 진행 여부를 아직 기록하지 않았어도 그대로 둔다. */
    @Test
    void keepsPastInterview() {
        agreed();
        expireAll();
        saveWithoutImpact();
        assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED'")).isOne();
        assertThat(active()).isEqualTo(2);
    }

    /** 면접 결과와 채용 확인 기한, 동의 기록은 변경 대상에서 제외된다. */
    @Test
    void doesNotTouchHire() {
        held();
        reports.report(owner, id, hire(false));
        saveWithoutImpact();
        assertThat(count("select count(*) from match_case where id=? and hiring_outcome='HIRED'")).isOne();
        assertThat(active()).isEqualTo(2);
    }

    /** 동일 건수라도 다른 강사와 면접으로 교체되면 기존 미리보기를 사용할 수 없다. */
    @Test
    void equalCountsWithDifferentPeopleAreRejected() {
        var next = moved();
        var first = jobs.preview(owner, job, 1, next).impact();
        changes.cancel(owner, id, new Seen(1, "SCHEDULING", null));
        teacher = searching(28000);
        assertThat(batch.fill(job)).isOne();
        var other = db.queryForObject("select id from match_case where instructor_id=?", UUID.class, teacher);
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, other);
        responses.respond(owner, other, round, Intent.WANT);
        responses.respond(instructor(), other, round, Intent.WANT);
        var second = jobs.preview(owner, job, 1, next).impact();
        assertThat(first.cancel()).isEqualTo(second.cancel()).isOne();
        assertThat(second.confirmation()).isNotEqualTo(first.confirmation());
        assertThatThrownBy(() -> jobs.revise(owner, job, 1, next, first.confirmation())).isInstanceOf(BusinessException.class);
        assertThat(jobs.detail(owner, job).rowVersion()).isOne();
    }

    /** 조율 회차를 올리지 않고 처음 제시한 후보도 기존 미리보기를 무효화한다. */
    @Test
    void newlyProposedSlotsInvalidateConfirmation() {
        var next = moved();
        var first = jobs.preview(owner, job, 1, next).impact();
        proposals.propose(owner, id, 1, times, VENUE);
        assertThatThrownBy(() -> jobs.revise(owner, job, 1, next, first.confirmation())).isInstanceOf(BusinessException.class);
        assertThat(count("select count(*) from interview where case_id=? and state='SCHEDULING'")).isOne();
    }

    /** 면접과 추천이 섞인 요청은 마지막 이력 저장이 실패해도 한꺼번에 되돌린다. */
    @Test
    void mixedChangesRollbackTogetherAndRetry() {
        agreed();
        var other = searching(27000);
        assertThat(batch.fill(job)).isOne();
        var next = moved();
        var plan = jobs.preview(owner, job, 1, next).impact();
        assertThat(plan.cancel()).isOne();
        assertThat(plan.end()).isOne();
        db.execute("alter table job_event add constraint fail_condition_history check (job_request_id <> '" + job
                + "' or event_type <> 'CONDITION_CHANGED')");
        try {
            assertThatThrownBy(() -> jobs.revise(owner, job, 1, next, plan.confirmation()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table job_event drop constraint fail_condition_history");
        }
        assertThat(active()).isEqualTo(2);
        assertThat(jobs.detail(owner, job).rowVersion()).isOne();
        assertThat(notices("INTERVIEW_CONDITION_CANCELLED")).isZero();
        assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED'")).isOne();
        assertThat(db.queryForObject("select state from match_case where instructor_id=?", String.class, other))
                .isEqualTo("RESPONDING");
        jobs.revise(owner, job, 1, next, plan.confirmation());
        assertCancelled();
        assertThat(db.queryForObject("select state from match_case where instructor_id=?", String.class, other))
                .isEqualTo("CLOSED");
    }

    /** 일정 확정이 먼저이면 재확인하고 조건 저장이 먼저이면 그 일정을 확정할 수 없다. */
    @Test
    void competesWithConfirmation() throws Exception {
        var slot = proposals.propose(owner, id, 1, times, VENUE).slotIds().getFirst();
        decisions.select(instructor(), id, 1, slot);
        var outcome = race(ownerChange(), () -> decisions.confirm(owner, id, 1, slot));
        assertThat(outcome).containsExactlyInAnyOrder(true, false);
        if (outcome.getFirst()) assertCancelled();
        else assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED'")).isOne();
    }

    /** 직접 취소와 자동 취소가 겹쳐도 한 번만 종료한다. */
    @Test
    void competesWithCancellation() throws Exception {
        var seen = agreed();
        assertThat(race(ownerChange(), () -> changes.cancel(instructor(), id, seen)))
                .containsExactlyInAnyOrder(true, false);
        assertThat(active()).isZero();
        assertThat(count("select count(*) from match_case where id=? and state='CLOSED'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type in "
                + "('INTERVIEW_CANCELLED','INTERVIEW_CONDITION_CANCELLED')")).isOne();
    }

    /** 이미 허가된 열람이 먼저 끝날 수 있으나 취소 커밋 뒤 다시 열람할 수 없다. */
    @Test
    void competesWithRead() throws Exception {
        agreed();
        race(ownerChange(), () -> {
            try {
                information.read(instructor(), id);
            } catch (BusinessException error) {
                assertThat(error.errorCode()).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND);
            }
        });
        assertCancelled();
        read(teacher, "/counterpart").andExpect(status().isNotFound());
    }

    /** 동시 중복 저장은 이력과 취소 알림을 한 번씩만 만든다. */
    @Test
    void competingSaves() throws Exception {
        agreed();
        var save = ownerChange();
        assertThat(race(save, save)).containsExactlyInAnyOrder(true, false);
        assertCancelled();
    }

    /** 화요일만 가능한 강사와 겹치지 않는 수요일 수업으로 옮긴다. */
    private JobDetails moved() {
        return edited("\"weekday\":2", "\"weekday\":3");
    }

    /** 경쟁 요청을 시작하기 전에 실제 사용자가 확인한 내용을 확정한다. */
    private Runnable ownerChange() {
        var next = moved();
        var plan = jobs.preview(owner, job, 1, next).impact();
        return () -> jobs.revise(owner, job, 1, next, plan.confirmation());
    }

    /** 지난 일정과 결과에 부수 효과가 없는지 검사한다. */
    private void saveWithoutImpact() {
        var next = moved();
        var plan = jobs.preview(owner, job, 1, next).impact();
        assertThat(plan.targets()).isEmpty();
        jobs.revise(owner, job, 1, next, plan.confirmation());
        assertThat(notices("INTERVIEW_CONDITION_CANCELLED") + notices("CONDITION_CHANGE_NOTICE")).isZero();
    }

    /** 별도 확인 회차를 만들지 않고 성사 이력과 자동 종료 사유를 구분한다. */
    private void assertCancelled() {
        assertThat(active()).isZero();
        assertThat(count("select count(*) from match_case where id=? and state='CLOSED' and close_reason='CONDITION_CHANGED'")).isOne();
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
        assertThat(count("select count(*) from match_round where case_id=? and outcome='MATCHED'")).isOne();
        assertThat(count("select count(*) from match_round where case_id=?")).isOne();
        assertThat(notices("INTERVIEW_CONDITION_CANCELLED")).isEqualTo(2);
        assertAnonymous();
    }

    /** 이력에는 자유 입력과 원장·강사의 정보가 포함되지 않는다. */
    private void assertAnonymous() {
        var contents = db.queryForList("""
                select details::text from progress_event where case_id=?
                and event_type in ('CONDITION_CHANGE_NOTICE','INTERVIEW_CONDITION_CANCELLED')
                """, String.class, id);
        assertThat(contents).isNotEmpty();
        for (String data : contents) {
            assertThat(data).doesNotContain(ADDRESS, VENUE, PHONE, NAME, "은하미술", "054-111", "비공개 소개",
                    owner.id().toString(), teacher.toString(), academy.toString(), "minimumPay\": {", "\"regions\"");
        }
    }
}
