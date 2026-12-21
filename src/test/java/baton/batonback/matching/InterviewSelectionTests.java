package baton.batonback.matching;

import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.shared.BusinessException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 선택과 다른 일정 요청을 같은 회차에서 경합시키고 결과의 공개 범위를 확인한다. */
class InterviewSelectionTests extends InterviewSupport {

    @Autowired private InterviewQuery query;

    /** 같은 선택을 다시 제출해도 강사 확인과 상대 알림은 하나다. */
    @Test
    void instructorSelectsOnceAndWaitsForOwner() throws Exception {
        var slots = proposals.propose(owner, id, 1, times, VENUE).slotIds();
        for (int i = 0; i < 2; i++) {
            decision(teacher, "select-slot", choice(1, slots.getFirst())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.selectedSlotId").value(slots.getFirst().toString()))
                    .andExpect(jsonPath("$.state").value("SCHEDULING"))
                    .andExpect(jsonPath("$.venue").doesNotHaveJsonPath());
        }
        for (var viewer : List.of(owner, instructor())) {
            var summary = query.list(viewer, null, 10).items().getFirst();
            assertThat(summary.awaitingOwnerConfirmation()).isTrue();
            assertThat(summary.selectedSlotId()).isEqualTo(slots.getFirst());
            assertThat(summary.slots()).noneMatch(slot -> slot.available());
        }
        assertThat(count("select count(*) from interview where case_id=? and instructor_confirmed_at is not null")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='SLOT_SELECTED'")).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='SLOT_SELECTED'",
                UUID.class, id)).containsExactly(owner.id());
        decision(teacher, "select-slot", choice(1, slots.getLast())).andExpect(status().isConflict());
        decision(teacher, "request-slots", "{\"scheduleVersion\":1}").andExpect(status().isConflict());
    }

    /** 다른 매칭의 후보와 제3자의 제출은 거절한다. */
    @Test
    void rejectsForeignCandidatesAndWrongRoles() throws Exception {
        var other = match(open());
        var outside = proposals.propose(owner, other, 1, times, null).slotIds().getFirst();
        var slot = proposals.propose(owner, id, 1, times, null).slotIds().getFirst();
        decision(owner.id(), "select-slot", choice(1, slot)).andExpect(status().isForbidden());
        decision(member("INSTRUCTOR"), "select-slot", choice(1, slot)).andExpect(status().isNotFound());
        decision(teacher, "select-slot", choice(1, outside)).andExpect(status().isConflict());
        decision(teacher, "select-slot", choice(2, slot)).andExpect(status().isConflict());
        decision(teacher, "select-slot", "{}").andExpect(status().isBadRequest());
        assertThatThrownBy(() -> db.update("""
                update interview set selected_slot_id=?, instructor_confirmed_at=now() where case_id=?
                """, outside, id)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    /** 다른 일정 요청은 회차를 한 번만 올리고 이전 후보를 보존한다. */
    @Test
    void startsAnEmptyRoundOnce() throws Exception {
        var old = proposals.propose(owner, id, 1, times, null).slotIds().getFirst();
        for (int i = 0; i < 2; i++) {
            decision(teacher, "request-slots", "{\"scheduleVersion\":1}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.scheduleVersion").value(2));
        }
        assertThat(count("select count(*) from notification where case_id=? and kind='OTHER_SLOTS_REQUESTED'")).isOne();
        assertThat(query.list(owner, null, 10).items().getFirst().needsProposal()).isTrue();
        var second = proposals.propose(owner, id, 2, times, null);
        assertThat(second.scheduleVersion()).isEqualTo(2);
        assertThat(count("select count(*) from interview_slot where case_id=?")).isEqualTo(6);
        decision(teacher, "request-slots", "{\"scheduleVersion\":1}").andExpect(status().isConflict());
        decision(teacher, "select-slot", choice(2, old)).andExpect(status().isConflict());
    }

    /** 원장이 확인하지 못한 채 시간이 지나면 같은 회차의 다른 후보를 고를 수 있다. */
    @Test
    void allowsAnotherFutureSlotOnceChoiceExpires() {
        var slots = proposals.propose(owner, id, 1, times, null).slotIds();
        var first = slots.getFirst();
        decisions.select(instructor(), id, 1, first);
        db.update("""
                update interview_slot set start_at=start_at-interval '1 day', end_at=end_at-interval '1 day' where id=?
                """, first);
        var item = query.list(instructor(), null, 10).items().getFirst();
        assertThat(item.selectedSlotId()).isNull();
        assertThat(item.slots().getLast().available()).isTrue();
        assertThatThrownBy(() -> decisions.select(instructor(), id, 1, first)).isInstanceOf(BusinessException.class);
        assertThat(decisions.select(instructor(), id, 1, slots.getLast()).selectedSlotId()).isEqualTo(slots.getLast());
        assertThat(count("select count(*) from notification where case_id=? and kind='SLOT_SELECTED'")).isEqualTo(2);
    }

    /** 강사가 두 화면에서 동시에 다른 결정을 제출해도 먼저 처리한 하나만 남는다. */
    @Test
    void serializesChoiceAgainstAnotherRound() throws Exception {
        var slot = proposals.propose(owner, id, 1, times, null).slotIds().getFirst();
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var select = pool.submit(() -> attempt(gate, () -> decisions.select(instructor(), id, 1, slot)));
            var change = pool.submit(() -> attempt(gate, () -> decisions.requestOthers(instructor(), id, 1)));
            assertThat(List.of(select.get(10, TimeUnit.SECONDS), change.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(count("""
                select count(*) from notification where case_id=? and kind in ('SLOT_SELECTED','OTHER_SLOTS_REQUESTED')
                """)).isOne();
    }

    /** 예상한 상태 충돌만 거절로 인정한다. */
    private boolean attempt(CyclicBarrier gate, Runnable action) throws Exception {
        gate.await(5, TimeUnit.SECONDS);
        try {
            action.run();
            return true;
        } catch (BusinessException conflict) {
            assertThat(conflict.errorCode()).isEqualTo(baton.batonback.shared.CommonErrorCode.STATE_CONFLICT);
            return false;
        }
    }
}
