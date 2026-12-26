package baton.batonback.matching;

import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.domain.matchcase.Hiring.Answer;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import baton.batonback.notification.application.command.EmailDispatch;
import baton.batonback.platform.NotificationMail;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 가상 회원이 실제로 일정과 채용 상태를 바꾸고 외부 전송 경계만 대체한다. */
class EmailDispatchTests extends HiringSupport {

    @Autowired private EmailDispatch dispatch;
    @Autowired private HiringDecisions hiringDecisions;
    @MockitoBean private NotificationMail sender;
    private final Instant since = Instant.now().minusMillis(1);

    /** 먼저 선택·확정한 뒤 작업을 실행하면 이미 지난 요청은 발송하지 않는다. */
    @Test
    void sendsConfirmedAfterCommitAndKeepsInboxUnread() {
        confirmInterview();
        when(sender.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(call.getArgument(1, String.class)).contains("면접 일정").doesNotContain(ADDRESS, VENUE, NAME);
            assertThat(call.getArgument(2, String.class)).doesNotContain(ADDRESS, VENUE, NAME, PHONE, "은하미술학원");
            return NotificationMail.Result.ACCEPTED;
        });
        dispatch.run(since, 100);
        dispatch.run(since, 100);
        verify(sender).send(eq(address(teacher)), anyString(), anyString());
        verify(sender).send(eq(address(owner.id())), anyString(), anyString());
        verifyNoMoreInteractions(sender);
        expect("INTERVIEW_CONFIRMED", "SENT", 2);
        expect("SLOT_SELECT_REQUEST", "SKIPPED", 1);
        expect("SLOT_SELECTED", "SKIPPED", 1);
    }

    /** 예약을 만든 뒤 한 사람은 설정을 끄고 다른 사람은 인증이 무효화된 경우다. */
    @Test
    void rechecksBothAccountsJustBeforeSending() {
        confirmInterview();
        db.update("update account set notify_email=false where id=?", teacher);
        db.update("update account set email_verified_at=null where id=?", owner.id());
        dispatch.run(since, 100);
        expect("INTERVIEW_CONFIRMED", "SKIPPED", 2);
        verifyNoInteractions(sender);
    }

    /** 최초 가동 이전의 유효한 대기도 일괄 발송하지 않는다. */
    @Test
    void excludesEarlierBacklog() {
        proposals.propose(owner, id, 1, times, VENUE);
        dispatch.run(Instant.now().plusSeconds(1), 100);
        expect("SLOT_SELECT_REQUEST", "SKIPPED", 1);
        verifyNoInteractions(sender);
    }

    /** 확정 직후 취소하면 이전 요청과 확정은 보내지 않고 취소를 통보한다. */
    @Test
    void skipsSupersededScheduleAndSendsOnlyCancellation() {
        var slot = confirmInterview();
        changes.cancel(owner, id, new Seen(1, "CONFIRMED", slot));
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(NotificationMail.Result.ACCEPTED);
        dispatch.run(since, 100);
        verify(sender).send(eq(address(teacher)), contains("취소"), anyString());
        verifyNoMoreInteractions(sender);
        expect("INTERVIEW_CONFIRMED", "SKIPPED", 2);
        expect("INTERVIEW_CANCELLED", "SENT", 1);
    }

    /** 전송 거부가 발생해도 후보 제시와 알림함 저장은 유지한다. */
    @Test
    void recordsRejectionWithoutUndoingBusinessChanges() {
        proposals.propose(owner, id, 1, times, VENUE);
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(NotificationMail.Result.REJECTED);
        dispatch.run(since, 100);
        expect("SLOT_SELECT_REQUEST", "FAILED", 1);
        assertThat(count("select count(*) from interview_slot where case_id=?")).isEqualTo(3);
    }

    /** 같은 회차에서 만료된 첫 선택과 두 번째 선택을 서로 다른 요청으로 구별한다. */
    @Test
    void sendsOnlyLatestSlotWithinSameSchedule() {
        var slots = proposals.propose(owner, id, 1, times, VENUE).slotIds();
        decisions.select(instructor(), id, 1, slots.getFirst());
        db.update("""
                update interview_slot set start_at=start_at-interval '1 day', end_at=end_at-interval '1 day'
                where id=?
                """, slots.getFirst());
        decisions.select(instructor(), id, 1, slots.get(1));
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(NotificationMail.Result.ACCEPTED);
        dispatch.run(since, 100);
        verify(sender).send(eq(address(owner.id())), anyString(), anyString());
        verifyNoMoreInteractions(sender);
        expect("SLOT_SELECTED", "SKIPPED", 1);
        expect("SLOT_SELECTED", "SENT", 1);
    }

    /** 채용 확인은 면접이 끝났어도 강사의 응답 기한이 남아 있으면 발송한다. */
    @Test
    void sendsHiringRequestToInstructorOnly() {
        held();
        reports.report(owner, id, hire(false));
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(NotificationMail.Result.ACCEPTED);
        dispatch.run(since, 100);
        verify(sender).send(eq(address(teacher)), anyString(), anyString());
        verifyNoMoreInteractions(sender);
        expect("HIRING_CONFIRM_REQUEST", "SENT", 1);
    }

    /** 이의가 접수된 채용 확인 요청은 기한이 아직 남아 있어도 무효다. */
    @Test
    void skipsDisputedHiring() {
        held();
        reports.report(owner, id, hire(false));
        hiringDecisions.respond(instructor(), id, Answer.DISPUTE);
        dispatch.run(since, 100);
        expect("HIRING_CONFIRM_REQUEST", "SKIPPED", 1);
        verifyNoInteractions(sender);
    }

    /** 최종 상태, 예약·선점 해제, 접수 시각과 서비스 안 읽음 상태까지 검증한다. */
    private void expect(String kind, String state, int expected) {
        assertThat(db.queryForObject("""
                select count(*) from notification n join notification_delivery d on n.id=d.notification_id
                where n.case_id=? and n.kind=? and d.delivery_state=? and n.read_at is null
                  and d.lease_until is null and d.next_attempt_at is null
                  and (d.sent_at is not null)=(d.delivery_state='SENT')
                """, Integer.class, id, kind, state)).isEqualTo(expected);
    }
}
