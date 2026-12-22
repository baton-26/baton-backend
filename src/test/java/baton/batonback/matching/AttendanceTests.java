package baton.batonback.matching;

import baton.batonback.matching.application.command.InterviewAttendance;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.matching.domain.matchcase.Attendance.Next;
import baton.batonback.matching.domain.matchcase.Attendance.Reason;
import baton.batonback.matching.domain.matchcase.Attendance.Status;
import baton.batonback.shared.BusinessException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 확정 회차에 한 번만 기록하고 후속 처리를 한 트랜잭션에서 마치는지 확인한다. */
class AttendanceTests extends DisclosureSupport {

    @Autowired private InterviewAttendance attendance;

    /** 첫 회차에서 원장이 선택한 진행함 요청이다. */
    private Attendance held(UUID slot) {
        return new Attendance(1, slot, Status.HELD, null, null);
    }

    /** 미진행 사유는 응답, 공개 이력, 알림에는 포함하지 않는다. */
    private Attendance absent(UUID slot, Next next) {
        return new Attendance(1, slot, Status.NOT_HELD, Reason.NO_SHOW, next);
    }

    /** 예정 종료 전과 다른 후보·회차, 권한이 없는 회원의 입력을 막는다. */
    @Test
    void validatesTimeIdentityAndReason() throws Exception {
        var slot = confirmed().selectedSlotId();
        var body = json.writeValueAsString(held(slot));
        decision(owner.id(), "attendance", body).andExpect(status().isConflict());
        expireAll();
        decision(teacher, "attendance", body).andExpect(status().isForbidden());
        decision(member("OWNER"), "attendance", body).andExpect(status().isNotFound());
        decision(owner.id(), "attendance", body.replace("HELD", "NOT_HELD")).andExpect(status().isBadRequest());
        decision(owner.id(), "attendance", json.writeValueAsString(held(UUID.randomUUID())))
                .andExpect(status().isConflict());
        decision(owner.id(), "attendance", json.writeValueAsString(new Attendance(2, slot, Status.HELD, null, null)))
                .andExpect(status().isConflict());
        assertThat(count("select count(*) from interview where case_id=? and held_status is null")).isOne();
    }

    /** 미확정 후보는 시간이 지나도 진행이나 미진행을 결정할 수 없다. */
    @Test
    void selectionAloneIsInsufficient() {
        var slot = proposals.propose(owner, id, 1, times, null).slotIds().getFirst();
        decisions.select(instructor(), id, 1, slot);
        expireAll();
        assertThatThrownBy(() -> attendance.record(owner, id, held(slot))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> db.update("update interview set held_status='HELD' where case_id=?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 진행함을 대신 기록해도 원래 원장·강사만 유효한 동의로 열람할 수 있다. */
    @Test
    void operatorRecordsWithOwnIdentity() throws Exception {
        var slot = agreed().selectedSlotId();
        expireAll();
        var operator = member("OPERATOR");
        var body = json.writeValueAsString(held(slot));
        for (var actor : new UUID[]{owner.id(), operator, operator}) {
            mvc.perform(post("/api/v1/admin/interviews/" + id + "/attendance")
                    .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(actor.equals(operator) ? status().isOk() : status().isForbidden());
        }
        assertThat(db.queryForObject("select held_recorded_by from interview where case_id=?", UUID.class, id))
                .isEqualTo(operator);
        assertThat(count("select count(*) from audit_event where target_id=? and action='RECORD_ATTENDANCE'")).isOne();
        assertThat(count("select count(*) from match_case where id=? and state='INTERVIEWING'")).isOne();
        read(teacher, "/counterpart").andExpect(status().isOk());
        read(operator, "/counterpart").andExpect(status().isForbidden());
    }

    /** 1회차 미진행 내역은 사라지지 않으며 새 일정은 선택·동의 없이 시작한다. */
    @Test
    void preservesHistoryAndRequiresNewAgreement() throws Exception {
        var slot = agreed().selectedSlotId();
        expireAll();
        var command = absent(slot, Next.RESCHEDULE);
        for (int retry = 0; retry < 2; retry++) {
            decision(owner.id(), "attendance", json.writeValueAsString(command)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.scheduleVersion").value(2)).andExpect(jsonPath("$.reason").doesNotExist());
        }
        assertThat(active()).isZero();
        assertThat(count("""
                select count(*) from interview where case_id=? and state='SCHEDULING' and selected_slot_id is null
                    and held_status is null and venue is null and owner_confirmed_at is null
                """)).isOne();
        assertThat(count("""
                select count(*) from progress_event where case_id=? and event_type='INTERVIEW_ATTENDANCE'
                    and visibility='OPERATOR_ONLY' and details->>'reason'='NO_SHOW'
                """)).isOne();
        var next = proposals.propose(owner, id, 2, times, null).slotIds().getFirst();
        decisions.select(instructor(), id, 2, next);
        decisions.confirm(owner, id, 2, next);
        assertThatThrownBy(() -> attendance.record(owner, id, command)).isInstanceOf(BusinessException.class);
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        expireAll();
        attendance.record(owner, id, new Attendance(2, next, Status.HELD, null, null));
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERVIEW_ATTENDANCE'"))
                .isEqualTo(2);
    }

    /** 미진행 종료를 동시에 다시 보내도 각 당사자는 종료 안내를 한 번만 받는다. */
    @Test
    void concurrentClosureEndsDisclosureAndBlocksImmediateRematch() throws Exception {
        var command = absent(agreed().selectedSlotId(), Next.CLOSE);
        expireAll();
        assertThat(race(() -> attendance.record(owner, id, command),
                () -> attendance.record(owner, id, command))).containsOnly(true);
        assertThat(active()).isZero();
        assertThat(count("select count(*) from match_case where id=? and close_reason='INTERVIEW_NOT_HELD'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERVIEW_NOT_HELD'")).isEqualTo(2);
        assertThat(batch.fill(job)).isZero();
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
    }

    /** 진행과 미진행을 동시에 입력하면 먼저 저장된 결과만 반영한다. */
    @Test
    void competingRecordsHaveOneWinner() throws Exception {
        var slot = agreed().selectedSlotId();
        expireAll();
        assertThat(race(() -> attendance.record(owner, id, held(slot)),
                () -> attendance.record(owner, id, absent(slot, Next.CLOSE)))).containsExactlyInAnyOrder(true, false);
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERVIEW_ATTENDANCE'")).isOne();
    }

    /** 미진행 안내가 실패하면 진행 기록과 동의 종료를 함께 되돌린다. */
    @Test
    void failedNotificationRollsBackEverything() {
        var slot = agreed().selectedSlotId();
        expireAll();
        db.execute("alter table notification add constraint fail_absence check (case_id <> '" + id
                + "' or kind <> 'INTERVIEW_NOT_HELD')");
        try {
            assertThatThrownBy(() -> attendance.record(owner, id, absent(slot, Next.CLOSE)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table notification drop constraint fail_absence");
        }
        assertThat(active()).isEqualTo(2);
        assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERVIEW_ATTENDANCE'")).isZero();
    }
}
