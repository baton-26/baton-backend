package baton.batonback.matching;

import baton.batonback.notification.application.command.EmailDispatch;
import baton.batonback.notification.application.command.EmailTransactions;
import baton.batonback.platform.NotificationMail;
import baton.batonback.platform.NotificationMail.Result;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 실제 후보 요청 한 건을 시간 이동과 다른 트랜잭션으로 처리해 중복·유실 경계를 검증한다. */
class EmailRetryTests extends InterviewSupport {

    @Autowired private EmailDispatch dispatch;
    @Autowired private EmailTransactions transactions;
    @MockitoBean private NotificationMail sender;
    @MockitoSpyBean private Clock clock;
    private final Instant since = Instant.now().minusSeconds(1);
    private UUID delivery;
    private Instant first;

    /** 추천과 면접 준비는 실제 시각으로 마치고, 발송 직전부터 테스트 시계로 전환한다. */
    @BeforeEach
    void schedule() {
        proposals.propose(owner, id, 1, times, VENUE);
        delivery = db.queryForObject("""
                select d.id from notification_delivery d join notification n on n.id=d.notification_id
                where n.kind='SLOT_SELECT_REQUEST' and n.case_id=? and n.recipient_id=?
                """, UUID.class, id, teacher);
        first = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(2);
        at(first);
    }

    /** 매번 실패한 시각부터 기다린다. 재시도 직전에는 선점하지 않고 네 번째 실패로 끝낸다. */
    @Test
    void stopsAfterFourAttempts() {
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(Result.TEMPORARY_FAILURE);
        var now = first;
        int attempts = 0;
        for (int minutes : new int[]{1, 5, 30}) {
            dispatch.run(since, 20);
            attempts++;
            now = now.plusSeconds(minutes * 60L);
            expect("PENDING", attempts, "SMTP_TEMPORARY", now);
            at(now.minusMillis(1));
            dispatch.run(since, 20);
            verify(sender, times(attempts)).send(anyString(), anyString(), anyString());
            at(now);
        }
        dispatch.run(since, 20);
        expect("FAILED", 4, "RETRY_EXHAUSTED", null);
        at(now.plusSeconds(3600));
        dispatch.run(since, 20);
        verify(sender, times(4)).send(anyString(), anyString(), anyString());
    }

    /** 성공하면 다음 예약과 오류 분류를 비우고, 미열람 상태여도 재전송하지 않는다. */
    @Test
    void acceptsRetryOnceEvenIfUnread() {
        when(sender.send(anyString(), anyString(), anyString()))
                .thenReturn(Result.TEMPORARY_FAILURE, Result.ACCEPTED);
        dispatch.run(since, 20);
        at(first.plusSeconds(60));
        dispatch.run(since, 20);
        at(first.plusSeconds(3600));
        dispatch.run(since, 20);
        expect("SENT", 2, null, null);
        verify(sender, times(2)).send(anyString(), anyString(), anyString());
    }

    /** 사용자 설정이 대기 중 바뀐 경우에는 실패 횟수를 더하지 않는다. */
    @Test
    void skipsRetryAfterOptOut() {
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(Result.TEMPORARY_FAILURE);
        dispatch.run(since, 20);
        db.update("update account set notify_interview_change=false where id=?", teacher);
        at(first.plusSeconds(60));
        dispatch.run(since, 20);
        expect("SKIPPED", 1, null, null);
        verify(sender).send(anyString(), anyString(), anyString());
    }

    /** 발송 대기 중 강사가 이미 선택했다면 최초 요청을 재전송하지 않는다. */
    @Test
    void skipsSupersededRequestOnRetry() {
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(Result.TEMPORARY_FAILURE);
        dispatch.run(since, 20);
        db.update("update account set notify_email=false where id=?", owner.id());
        var slot = db.queryForObject("select id from interview_slot where case_id=? order by start_at limit 1",
                UUID.class, id);
        decisions.select(instructor(), id, 1, slot);
        at(first.plusSeconds(60));
        dispatch.run(since, 20);
        expect("SKIPPED", 1, null, null);
        verify(sender).send(anyString(), anyString(), anyString());
    }

    /** 명시적 영구 거부와 접수 불명 모두 자동 재시도를 금지하되 서로 다른 분류를 남긴다. */
    @ParameterizedTest
    @CsvSource({"REJECTED,SMTP_REJECTED", "UNKNOWN,ACCEPTANCE_UNKNOWN"})
    void neverRetriesFinalOutcomes(Result result, String code) {
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(result);
        dispatch.run(since, 20);
        at(first.plusSeconds(3600));
        dispatch.run(since, 20);
        expect("FAILED", 1, code, null);
        verify(sender).send(anyString(), anyString(), anyString());
    }

    /** 두 작업이 동시에 대기 목록을 조회하더라도 하나만 발송한다. */
    @Test
    void onlyOneWorkerSends() throws Exception {
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(Result.ACCEPTED);
        assertThat(race(() -> dispatch.run(since, 20), () -> dispatch.run(since, 20))).containsOnly(true);
        expect("SENT", 1, null, null);
        verify(sender).send(anyString(), anyString(), anyString());
    }

    /** 접수 후 프로세스가 멈춘 상황을 재현한다. 만료 전후 모두 새 전송을 하지 않는다. */
    @Test
    void resolvesAbandonedClaimWithoutReplayingAndIgnoresLateResult() {
        var claim = transactions.prepare(delivery, since).orElseThrow().claim();
        at(claim.until().minusMillis(1));
        dispatch.run(since, 20);
        assertThat(transactions.prepare(delivery, since)).isEmpty();
        assertThat(db.queryForObject("select lease_until from notification_delivery where id=?",
                Timestamp.class, delivery).toInstant()).isEqualTo(claim.until());
        at(claim.until());
        dispatch.run(since, 20);
        expect("FAILED", 1, "ACCEPTANCE_UNKNOWN", null);
        transactions.finish(claim, Result.ACCEPTED);
        dispatch.run(since, 20);
        expect("FAILED", 1, "ACCEPTANCE_UNKNOWN", null);
        verifyNoInteractions(sender);
    }

    /** 이전 시도의 중복 콜백은 다음 시도의 처리 기한과 횟수를 덮을 수 없다. */
    @Test
    void previousAttemptCannotCompleteNewLease() {
        var previous = transactions.prepare(delivery, since).orElseThrow().claim();
        transactions.finish(previous, Result.TEMPORARY_FAILURE);
        at(first.plusSeconds(60));
        var current = transactions.prepare(delivery, since).orElseThrow().claim();
        transactions.finish(previous, Result.ACCEPTED);
        transactions.finish(current, Result.REJECTED);
        expect("FAILED", 2, "SMTP_REJECTED", null);
    }

    /** 백그라운드 작업과 트랜잭션 안의 호출이 같은 현재 시각을 쓰게 한다. */
    private void at(Instant time) {
        doReturn(time).when(clock).instant();
    }

    /** 시도 번호, 예약 시각, 상태·접수 시각의 일관성, 선점 해제와 미열람 상태를 함께 확인한다. */
    private void expect(String state, int attempts, String error, Instant next) {
        var row = db.queryForMap("""
                select d.*, n.read_at from notification_delivery d join notification n on n.id=d.notification_id
                where d.id=?
                """, delivery);
        assertThat(row.get("delivery_state")).isEqualTo(state);
        assertThat(row.get("attempt_count")).isEqualTo(attempts);
        assertThat(row.get("last_error_code")).isEqualTo(error);
        assertThat(row.get("next_attempt_at")).isEqualTo(next == null ? null : Timestamp.from(next));
        assertThat(row.get("lease_until")).isNull();
        assertThat(row.get("sent_at") != null).isEqualTo("SENT".equals(state));
        assertThat(row.get("read_at")).isNull();
    }
}
