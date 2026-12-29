package baton.batonback.matching;

import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 확정·재조율·취소가 경쟁해도 한 회차의 이력과 알림이 일치하는지 검사한다. */
class InterviewChangeTests extends InterviewSupport {

    /** 원래 확정 시각은 유지하고 변경된 약속은 양쪽이 다시 확인한다. */
    @Test
    void reschedulesOnceAndConfirmsNewTime() throws Exception {
        var old = confirmInterview();
        var first = firstConfirmation();
        for (int i = 0; i < 2; i++) {
            decision(teacher, "reschedule", confirmed(old)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.scheduleVersion").value(2))
                    .andExpect(jsonPath("$.state").value("SCHEDULING"))
                    .andExpect(jsonPath("$.selectedSlotId").isEmpty());
        }
        assertThat(count("""
                select count(*) from interview where case_id=? and venue is null and selected_slot_id is null
                    and owner_confirmed_at is null and instructor_confirmed_at is null
                """)).isOne();
        assertThat(count("select count(*) from audit_event where target_id=? and action='RESCHEDULE'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERVIEW_RESCHEDULED'")).isOne();
        var slot = proposals.propose(owner, id, 2, times, null).slotIds().getLast();
        decision(teacher, "reschedule", confirmed(old)).andExpect(status().isConflict());
        decision(owner.id(), "cancel", confirmed(old)).andExpect(status().isConflict());
        decision(teacher, "select-slot", choice(2, old)).andExpect(status().isConflict());
        decisions.select(instructor(), id, 2, slot);
        decisions.confirm(owner, id, 2, slot);
        assertThat(firstConfirmation()).isEqualTo(first);
        assertThat(count("select count(*) from interview where case_id=? and owner_confirmed_at>first_confirmed_at")).isOne();
        assertThat(count("select count(*) from interview_slot where case_id=?")).isEqualTo(6);
    }

    /** 취소 버튼의 재전송은 이전 성사 기록과 종료 사유를 바꾸지 않는다. */
    @Test
    void cancelsOnceWithoutClosingTheRecommendationAgain() throws Exception {
        var slot = confirmInterview();
        decision(member("INSTRUCTOR"), "cancel", confirmed(slot)).andExpect(status().isNotFound());
        decision(teacher, "cancel", confirmed(UUID.randomUUID())).andExpect(status().isConflict());
        for (int i = 0; i < 2; i++) {
            decision(owner.id(), "cancel", confirmed(slot)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("CANCELLED"));
        }
        assertThat(count("select count(*) from match_case where id=? and state='CLOSED' and close_reason='INTERVIEW_CANCELLED'")).isOne();
        assertThat(count("select count(*) from match_round where case_id=? and outcome='MATCHED'")).isOne();
        assertThat(count("select count(*) from audit_event where target_id=? and action='CANCEL'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERVIEW_CANCELLED'")).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='INTERVIEW_CANCELLED'",
                UUID.class, id)).containsExactly(teacher);
        assertThat(batch.fill(job)).isZero();
    }

    /** 재검수 중 확정된 면접도 강사가 한 번만 취소할 수 있고 재조율은 불가능하다. */
    @Test
    void cancelsConfirmedDuringReviewWithoutAllowingOtherChanges() throws Exception {
        var slot = confirmInterview();
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        decision(teacher, "reschedule", confirmed(slot)).andExpect(status().isNotFound());
        decision(member("INSTRUCTOR"), "cancel", confirmed(slot)).andExpect(status().isNotFound());
        decision(teacher, "cancel", confirmed(UUID.randomUUID())).andExpect(status().isConflict());
        for (int i = 0; i < 2; i++) {
            decision(teacher, "cancel", confirmed(slot)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("CANCELLED"));
        }
        assertThat(count("select count(*) from audit_event where target_id=? and action='CANCEL'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERVIEW_CANCELLED'")).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='INTERVIEW_CANCELLED'",
                UUID.class, id)).containsExactly(owner.id());
    }

    /** 보완 요청 시 원장도 조율 중인 일정을 취소할 수 있다. */
    @Test
    void ownerCanCancelWhileSupplementIsRequired() throws Exception {
        db.update("update academy set verification_status='SUPPLEMENT_REQUESTED' where id=?", academy);
        decision(owner.id(), "cancel", """
                {"scheduleVersion":1,"state":"SCHEDULING","selectedSlotId":null}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("CANCELLED"));
    }

    /** 선택 뒤의 재조율과 최종 확인이 동시에 성공할 수 없다. */
    @Test
    void onlyOneDecisionWinsForTheSameSelection() throws Exception {
        var slot = proposals.propose(owner, id, 1, times, VENUE).slotIds().getFirst();
        decisions.select(instructor(), id, 1, slot);
        var seen = new Seen(1, "SCHEDULING", slot);
        assertThat(race(() -> decisions.confirm(owner, id, 1, slot),
                () -> changes.reschedule(instructor(), id, seen))).containsExactlyInAnyOrder(true, false);
        assertThat(count("""
                select count(*) from progress_event where case_id=?
                    and event_type in ('INTERVIEW_CONFIRMED','INTERVIEW_RESCHEDULED')
                """)).isOne();
    }

    /** 양측의 요청 가운데 먼저 반영된 결정만 유지한다. */
    @Test
    void rescheduleAndCancellationCannotBothWin() throws Exception {
        var seen = new Seen(1, "CONFIRMED", confirmInterview());
        assertThat(race(() -> changes.reschedule(owner, id, seen),
                () -> changes.cancel(instructor(), id, seen))).containsExactlyInAnyOrder(true, false);
        assertThat(count("select count(*) from audit_event where target_id=? and action in ('RESCHEDULE','CANCEL')")).isOne();
    }

    /** 시작 시각이 지난 면접은 제외 등록으로도 취소하지 않는다. */
    @Test
    void protectsStartedInterview() throws Exception {
        var slot = confirmInterview();
        expireAll();
        decision(owner.id(), "reschedule", confirmed(slot)).andExpect(status().isConflict());
        decision(teacher, "cancel", confirmed(slot)).andExpect(status().isConflict());
        profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERVIEW_CANCELLED'")).isZero();
    }

    /** 제외 사실은 운영자 이력에만 남기고 해제해도 확정이 되살아나지 않는다. */
    @Test
    void cancelsFutureInterviewOnExclusionAndStartsFreshOnRematch() {
        confirmInterview();
        var exclusion = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='EXCLUDED_AUTO_CLOSED' and visibility='OPERATOR_ONLY'")).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='INTERVIEW_CANCELLED'",
                UUID.class, id)).containsExactly(owner.id());
        profiles.remove(instructor(), exclusion.id());
        assertThat(batch.fill(job)).isZero();
        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(31500), null, null);
        assertThat(match(job)).isEqualTo(id);
        assertThat(count("""
                select count(*) from interview where case_id=? and schedule_version=2 and selected_slot_id is null
                    and first_confirmed_at is null and owner_confirmed_at is null and instructor_confirmed_at is null
                """)).isOne();
    }

    /** 취소가 실패하면 조율 중 상태를 유지하고 이전 만료 작업도 무해해야 한다. */
    @Test
    void rollsBackBeforePublishingVacancy() {
        proposals.propose(owner, id, 1, times, VENUE);
        expireAll();
        var seen = new Seen(1, "SCHEDULING", null);
        db.execute("alter table notification add constraint fail_cancel check (case_id <> '" + id
                + "' or kind <> 'INTERVIEW_CANCELLED')");
        try {
            assertThatThrownBy(() -> changes.cancel(instructor(), id, seen)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table notification drop constraint fail_cancel");
        }
        assertThat(count("select count(*) from interview where case_id=? and state='SCHEDULING'")).isOne();
        assertThat(count("select count(*) from match_case where id=? and state='INTERVIEWING'")).isOne();
        assertThat(count("select count(*) from audit_event where target_id=? and action='CANCEL'")).isZero();
        changes.cancel(instructor(), id, seen);
        assertThat(proposals.checkExpiry(id, 1)).isFalse();
    }

    /** 화면에서 읽은 회차·상태·선택을 그대로 전송한다. */
    private String confirmed(UUID slot) {
        return """
                {"scheduleVersion":1,"state":"CONFIRMED","selectedSlotId":"%s"}
                """.formatted(slot);
    }

    /** 첫 확정 시각을 현재 확정 시각과 별도로 확인한다. */
    private Instant firstConfirmation() {
        return db.queryForObject("select first_confirmed_at from interview where case_id=?", java.sql.Timestamp.class, id)
                .toInstant();
    }
}
