package baton.batonback.matching;

import baton.batonback.matching.application.command.InterviewProposals.Result;
import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.matching.application.query.InterviewResult.OwnerDetail;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** PostgreSQL 행 잠금·무결성·롤백을 실제 트랜잭션에서 확인한다. */
class InterviewProposalTests extends InterviewSupport {

    @Autowired private InterviewQuery query;

    /** 같은 제시를 동시에 받아도 원래 후보 번호를 돌려주고 중복 알림을 만들지 않는다. */
    @Test
    void serializesTwoSubmissionsAndPreservesFirstVenue() throws Exception {
        var barrier = new CyclicBarrier(2);
        Callable<Result> submit = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return proposals.propose(owner, id, 1, times, VENUE);
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(submit);
            var second = pool.submit(submit);
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
        }
        assertThatThrownBy(() -> proposals.propose(owner, id, 1, times, "다른 장소"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
        assertThat(count("select count(*) from interview_slot where case_id=?")).isEqualTo(3);
        assertThat(count("select count(*) from notification where case_id=? and kind='SLOT_SELECT_REQUEST'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='SLOTS_PROPOSED'")).isOne();
        assertThat(((OwnerDetail) query.detail(owner, id)).venue()).isEqualTo(VENUE);
    }

    /** 제외로 취소된 뒤 같은 강사에게 재추천되면 이전 장소와 후보를 새 면접에 표시하지 않는다. */
    @Test
    void clearsVenueAndHidesPreviousSlotsOnRematch() {
        proposals.propose(owner, id, 1, times, VENUE);
        var exclusion = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(query.list(owner, null, 10).items()).isEmpty();
        assertThat(query.list(instructor(), null, 10).items()).isEmpty();
        profiles.remove(instructor(), exclusion.id());
        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(31500), null, null);
        assertThat(match(job)).isEqualTo(id);
        var detail = (OwnerDetail) query.detail(owner, id);
        assertThat(detail.venue()).isEqualTo(ADDRESS);
        assertThat(detail.summary().scheduleVersion()).isEqualTo(2);
        assertThat(detail.summary().slots()).isEmpty();
        assertThat(count("select count(*) from interview_slot where case_id=? and schedule_version=1")).isEqualTo(3);
        assertThatThrownBy(() -> proposals.propose(owner, id, 1, times, VENUE))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
    }

    /** 강사 알림에 실패하면 장소와 후보, 진행 이력도 남기지 않는다. */
    @Test
    void rollsBackTheWholeProposalWhenNotificationFails() {
        db.execute("alter table notification add constraint test_slot_notice check (case_id <> '" + id
                + "' or kind <> 'SLOT_SELECT_REQUEST')");
        try {
            assertThatThrownBy(() -> proposals.propose(owner, id, 1, times, VENUE))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(count("select count(*) from interview_slot where case_id=?")).isZero();
            assertThat(count("select count(*) from interview where case_id=? and venue is not null")).isZero();
            assertThat(count("select count(*) from progress_event where case_id=? and event_type='SLOTS_PROPOSED'")).isZero();
        } finally {
            db.execute("alter table notification drop constraint test_slot_notice");
        }
        assertThat(proposals.propose(owner, id, 1, times, VENUE).slotIds()).hasSize(3);
    }

    /** 도메인을 통하지 않고 쓰더라도 시간 단위와 회차 내 중복 제약이 적용된다. */
    @Test
    void databaseRejectsOverlapAndSubMinuteTimes() {
        proposals.propose(owner, id, 1, times, VENUE);
        for (var offset : new String[]{"30 minutes", "1 day 1 second", "1 day 1 microsecond"}) {
            assertThatThrownBy(() -> db.update("""
                    insert into interview_slot(id,case_id,schedule_version,start_at,end_at,proposed_by,created_at)
                    select ?, case_id, schedule_version, start_at + cast(? as interval),
                           end_at + cast(? as interval), proposed_by, now()
                    from interview_slot where case_id=? order by start_at limit 1
                    """, UUID.randomUUID(), offset, offset, id)).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(count("select count(*) from interview_slot where case_id=?")).isEqualTo(3);
    }
}
