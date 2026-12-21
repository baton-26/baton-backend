package baton.batonback.matching;

import baton.batonback.matching.application.command.InterviewDeadlineSweep;
import baton.batonback.matching.application.port.InterviewDeadlines;
import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.matching.application.query.InterviewResult.Candidate;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 후보의 조회 시점 유효성과 원장 안내의 저장 시점을 분리해 확인한다. */
class InterviewExpiryTests extends InterviewSupport {

    @Autowired private InterviewDeadlineSweep sweep;
    @Autowired private InterviewDeadlines deadlines;
    @Autowired private InterviewQuery query;

    /** 일부 후보만 만료됐다면 나머지 후보를 유지하고 재제시를 요청하지 않는다. */
    @Test
    void handlesPartialExpiryWithoutDependingOnScheduler() {
        assertThat(due()).isFalse();
        var result = proposals.propose(owner, id, 1, times, null);
        db.update("""
                update interview_slot set start_at=start_at-interval '1 day', end_at=end_at-interval '1 day' where id=?
                """, result.slotIds().getFirst());
        var item = query.list(instructor(), null, 10).items().getFirst();
        assertThat(item.slots()).extracting(Candidate::available).containsExactly(false, true, true);
        assertThat(item.needsProposal()).isFalse();
        assertThat(due()).isFalse();
        assertThat(proposals.checkExpiry(id, 1)).isFalse();
        assertThatThrownBy(() -> proposals.propose(owner, id, 1, times, VENUE))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
        sweep.run();
        assertThat(notices()).isZero();
    }

    /** 작업이 늦어져도 세 후보는 이미 만료로 표시되며 안내는 원장에게 회차당 한 번만 간다. */
    @Test
    void recordsOneNoticePerVersionAndPreservesHistory() {
        var previous = proposals.propose(owner, id, 1, times, VENUE);
        expireAll();
        var item = query.list(owner, null, 10).items().getFirst();
        assertThat(item.needsProposal()).isTrue();
        assertThat(item.slots()).noneMatch(Candidate::available);
        assertThat(notices()).isZero();
        assertThat(due()).isTrue();
        sweep.run();
        sweep.run();
        assertThat(due()).isFalse();
        assertThat(proposals.checkExpiry(id, 1)).isFalse();
        assertThat(notices()).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='SLOT_REPROPOSE_REQUEST'",
                UUID.class, id)).containsExactly(owner.id());

        var next = proposals.propose(owner, id, 1, times, null);
        assertThat(next.scheduleVersion()).isEqualTo(2);
        assertThat(next.slotIds()).doesNotContainAnyElementsOf(previous.slotIds());
        assertThat(count("select count(*) from interview_slot where case_id=?")).isEqualTo(6);
        assertThat(count("select count(*) from notification where case_id=? and kind='SLOT_SELECT_REQUEST'")).isEqualTo(2);
        assertThat(query.list(instructor(), null, 10).items().getFirst().slots()).extracting(Candidate::id)
                .containsExactlyElementsOf(next.slotIds());
        assertThatThrownBy(() -> proposals.propose(owner, id, 1, times, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
        expireAll();
        assertThat(proposals.checkExpiry(id, 1)).isFalse();
        sweep.run();
        assertThat(notices()).isEqualTo(2);
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='SLOTS_EXPIRED'"))
                .isEqualTo(2);
    }

    /** 대상을 읽은 직후 재제시·확정·취소되면 오래된 작업이 원장에게 알리지 않는다. */
    @Test
    void skipsSupersededConfirmedAndCancelledSchedules() {
        proposals.propose(owner, id, 1, times, null);
        expireAll();
        assertThat(due()).isTrue();
        proposals.propose(owner, id, 1, times, VENUE);
        assertThat(proposals.checkExpiry(id, 1)).isFalse();
        expireAll();
        for (var state : List.of("CONFIRMED", "CANCELLED", "CLOSED")) {
            db.update("update interview set state=? where case_id=?", state, id);
            assertThat(due()).isFalse();
            assertThat(proposals.checkExpiry(id, 2)).isFalse();
            assertThatThrownBy(() -> proposals.propose(owner, id, 2, times, null))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
        }
        sweep.run();
        assertThat(notices()).isZero();
    }

    /** 만료 안내를 저장하지 못하면 만료 이력도 되돌려 다음 점검 때 재시도한다. */
    @Test
    void retriesExpiredNoticeAfterRollback() {
        proposals.propose(owner, id, 1, times, null);
        expireAll();
        db.execute("alter table notification add constraint test_slot_expiry check (case_id <> '" + id
                + "' or kind <> 'SLOT_REPROPOSE_REQUEST')");
        try {
            sweep.run();
            assertThat(due()).isTrue();
            assertThat(notices()).isZero();
            assertThat(count("select count(*) from progress_event where case_id=? and event_type='SLOTS_EXPIRED'")).isZero();
        } finally {
            db.execute("alter table notification drop constraint test_slot_expiry");
        }
        sweep.run();
        assertThat(notices()).isOne();
    }

    /** 아직 처리할 현재 면접이 정기 작업의 조회 대상에 있는지 확인한다. */
    private boolean due() {
        return Boolean.TRUE.equals(tx.execute(status -> deadlines.due(Instant.now(), null, 100).stream()
                .anyMatch(target -> target.caseId().equals(id))));
    }

    /** 강사 선택 요청과 구분해 원장 재제시 요청만 센다. */
    private int notices() {
        return count("select count(*) from notification where case_id=? and kind='SLOT_REPROPOSE_REQUEST'");
    }
}
