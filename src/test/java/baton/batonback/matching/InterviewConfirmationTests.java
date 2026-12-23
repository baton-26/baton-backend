package baton.batonback.matching;

import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.shared.BusinessException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 원장의 확인과 후보 만료가 같은 일정에 중복 적용되지 않는지 검사한다. */
class InterviewConfirmationTests extends InterviewSupport {

    @Autowired private InterviewQuery query;

    /** 일정 확정만으로 공개하지 않고 양쪽에 다음 절차를 한 번씩 안내한다. */
    @Test
    void confirmsOnceAndKeepsVenuePrivate() throws Exception {
        var slot = confirmInterview();
        var before = query.list(instructor(), null, 10).items().getFirst();
        assertThat(before.confirmedAt()).isNotNull();
        assertThat(before.canReviewDisclosure()).isTrue();
        assertThat(before.awaitingOwnerConfirmation()).isFalse();
        assertThat(before.selectedSlotId()).isEqualTo(slot);
        decision(owner.id(), "confirm", choice(1, slot)).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CONFIRMED"))
                .andExpect(jsonPath("$.venue").doesNotHaveJsonPath());
        assertThat(query.list(owner, null, 10).items().getFirst().confirmedAt()).isEqualTo(before.confirmedAt());
        assertThat(count("select count(*) from interview where case_id=? and first_confirmed_at=owner_confirmed_at")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERVIEW_CONFIRMED'")).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='INTERVIEW_CONFIRMED'",
                UUID.class, id)).containsExactlyInAnyOrder(teacher, owner.id());
        assertThatThrownBy(() -> proposals.propose(owner, id, 1, times, VENUE))
                .isInstanceOf(BusinessException.class);
        expireAll();
        assertThat(proposals.checkExpiry(id, 1)).isFalse();
        assertThat(count("select count(*) from notification where case_id=? and kind='SLOT_REPROPOSE_REQUEST'")).isZero();
    }

    /** 원장의 최종 확인은 해당 강사가 고른 유효한 한 후보에 한정한다. */
    @Test
    void checksRoleVersionChoiceAndTimeAfterLock() throws Exception {
        var slots = proposals.propose(owner, id, 1, times, VENUE).slotIds();
        var slot = slots.getFirst();
        decision(owner.id(), "confirm", choice(1, slot)).andExpect(status().isConflict());
        decisions.select(instructor(), id, 1, slot);
        decision(teacher, "confirm", choice(1, slot)).andExpect(status().isForbidden());
        decision(member("OWNER"), "confirm", choice(1, slot)).andExpect(status().isNotFound());
        for (var wrong : List.of(choice(2, slot), choice(1, slots.getLast()))) {
            decision(owner.id(), "confirm", wrong).andExpect(status().isConflict());
        }
        expireAll();
        decision(owner.id(), "confirm", choice(1, slot)).andExpect(status().isConflict());
        assertThat(proposals.checkExpiry(id, 1)).isTrue();
        assertThat(count("select count(*) from interview where case_id=? and first_confirmed_at is null")).isOne();
    }

    /** 두 번째 수신자 기록이 실패하면 첫 알림과 이력까지 모두 되돌린다. */
    @Test
    void rollsBackIncompleteConfirmation() {
        var slot = proposals.propose(owner, id, 1, times, null).slotIds().getFirst();
        decisions.select(instructor(), id, 1, slot);
        db.execute("alter table notification add constraint fail_confirmation check (case_id <> '"
                + id + "' or recipient_id <> '" + owner.id() + "' or kind <> 'INTERVIEW_CONFIRMED')");
        try {
            assertThatThrownBy(() -> decisions.confirm(owner, id, 1, slot)).isInstanceOf(RuntimeException.class);
        } finally {
            db.execute("alter table notification drop constraint fail_confirmation");
        }
        assertThat(count("select count(*) from interview where case_id=? and state='SCHEDULING'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERVIEW_CONFIRMED'")).isZero();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='INTERVIEW_CONFIRMED'")).isZero();
        decisions.confirm(owner, id, 1, slot);
    }
}
