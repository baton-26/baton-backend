package baton.batonback.matching;

import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** 업무 트랜잭션 안에서 수신자별로 서비스 알림과 이메일 대기가 함께 저장되는지 검증한다. */
class NotificationTargetTests extends HiringSupport {

    @Autowired private MatchNotifications notifications;

    /** 전체 수신과 면접 수신을 모두 켜야 하며 추천 설정은 무관하다. */
    @Test
    void appliesEachMembersSettingsOnlyToEmail() {
        db.update("update account set notify_interview_change=false where id=?", teacher);
        db.update("update account set notify_new_match=false where id=?", owner.id());
        var slot = confirmInterview();
        expect(teacher, "SLOT_SELECT_REQUEST", "SKIPPED");
        expect(teacher, "INTERVIEW_CONFIRMED", "SKIPPED");
        expect(owner.id(), "SLOT_SELECTED", "PENDING");
        expect(owner.id(), "INTERVIEW_CONFIRMED", "PENDING");
        db.update("update account set notify_email=false where id=?", owner.id());
        changes.cancel(instructor(), id, new Seen(1, "CONFIRMED", slot));
        expect(owner.id(), "INTERVIEW_CANCELLED", "SKIPPED");
        assertThat(notices("INTERVIEW_CANCELLED")).isOne();
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.kind in ('MATCHED','DISCLOSURE_READY')
                """)).isZero();
    }

    /** 채용 확인은 강사에게만, 동의 완료 알림은 서비스 안에서만 전달한다. */
    @Test
    void queuesOnlyTheHiringRequestForTheInstructor() {
        held();
        reports.report(owner, id, hire(false));
        assertThat(notices("HIRING_CONFIRM_REQUEST")).isOne();
        expect(teacher, "HIRING_CONFIRM_REQUEST", "PENDING");
        assertThat(notices("DISCLOSURE_READY")).isEqualTo(2);
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.kind='DISCLOSURE_READY'
                """)).isZero();
    }

    /** 미인증 주소와 비활성 계정에는 선택 메일을 예약하지 않는다. */
    @Test
    void skipsUnverifiedOrInactiveRecipients() {
        db.update("update account set email_verified_at=null where id=?", teacher);
        db.update("update account set status='SUSPENDED' where id=?", owner.id());
        tx.executeWithoutResult(status -> {
            notifications.interview(id, UUID.randomUUID(), teacher, InterviewNotice.INTERVIEW_PLACE_CHANGED, start);
            notifications.interview(id, UUID.randomUUID(), owner.id(), InterviewNotice.CONDITION_CHANGE_NOTICE, start);
        });
        expect(teacher, "INTERVIEW_PLACE_CHANGED", "SKIPPED");
        expect(owner.id(), "CONDITION_CHANGE_NOTICE", "SKIPPED");
    }

    /** 업무 롤백과 동일 사건 동시 저장 모두 알림·전달 상태에 함께 반영된다. */
    @Test
    void rollsBackAndQueuesConcurrentEventsOnce() throws Exception {
        var event = UUID.randomUUID();
        Runnable write = () -> notifications.interview(id, event, teacher,
                InterviewNotice.INTERVIEW_CONDITION_CANCELLED, Instant.now());
        tx.executeWithoutResult(status -> {
            write.run();
            status.setRollbackOnly();
        });
        assertThat(notices("INTERVIEW_CONDITION_CANCELLED")).isZero();
        Runnable committed = () -> tx.executeWithoutResult(status -> write.run());
        assertThat(race(committed, committed)).containsExactly(true, true);
        assertThat(notices("INTERVIEW_CONDITION_CANCELLED")).isOne();
        expect(teacher, "INTERVIEW_CONDITION_CANCELLED", "PENDING");
    }

    /** 보내지 않는 메일의 예약 시각은 비어 있고 첫 읽음도 기록되지 않는다. */
    private void expect(UUID member, String kind, String state) {
        assertThat(db.queryForList("""
                select d.delivery_state from notification n join notification_delivery d on n.id=d.notification_id
                where n.case_id=? and n.recipient_id=? and n.kind=? and n.read_at is null and d.channel='EMAIL'
                and (d.next_attempt_at is not null)=(d.delivery_state='PENDING') and d.attempt_count=0
                """, String.class, id, member, kind)).containsExactly(state);
    }
}
