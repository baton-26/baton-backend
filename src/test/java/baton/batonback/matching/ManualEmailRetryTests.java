package baton.batonback.matching;

import baton.batonback.notification.application.command.EmailDispatch;
import baton.batonback.notification.application.command.EmailTransactions;
import baton.batonback.platform.CurrentUser;
import baton.batonback.platform.NotificationMail;
import baton.batonback.platform.NotificationMail.Result;
import baton.batonback.shared.BusinessException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 운영자 예약과 별도 트랜잭션인 자동 발송 작업의 경쟁을 실제 PostgreSQL에서 확인한다. */
@Import(ManualEmailRetryTests.ActivationOnly.class)
class ManualEmailRetryTests extends InterviewSupport {

    private static final Instant SINCE = Instant.parse("2026-01-01T00:00:00Z");
    @Autowired private EmailTransactions transactions;
    @Autowired private EmailDispatch dispatch;
    @MockitoBean private NotificationMail sender;
    @MockitoSpyBean private Clock clock;
    private CurrentUser operator;
    private UUID delivery;

    /** 테스트가 직접 발송 시점을 지정하므로 스케줄러 없이 가동 기준만 제공한다. */
    @TestConfiguration(proxyBeanMethods = false)
    static class ActivationOnly {

        /** 실제 메일 인증정보는 사용하지 않는다. */
        @Bean
        EmailTransactions.Activation activation() {
            return new EmailTransactions.Activation(SINCE);
        }
    }

    /** 최신 면접 후보 선택 요청을 자동 재시도 한도까지 실패한 상태로 준비한다. */
    @BeforeEach
    void exhausted() {
        operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
        proposals.propose(owner, id, 1, times, VENUE);
        delivery = failRequest(id, "SLOT_SELECT_REQUEST");
    }

    /** 기존 알림의 시도 횟수와 종료 코드를 설정한다. */
    private UUID failRequest(UUID match, String kind) {
        return db.queryForObject("""
                update notification_delivery d set delivery_state='FAILED', last_error_code='RETRY_EXHAUSTED',
                    attempt_count=4, next_attempt_at=null
                from notification n where n.id=d.notification_id and n.case_id=? and n.recipient_id=? and n.kind=?
                    and d.channel='EMAIL' returning d.id
                """, UUID.class, match, teacher, kind);
    }

    /** 운영자에게서 받은 시도 횟수만 요청에 넣는다. */
    private ResultActions retry(String token, UUID target, int attempts) throws Exception {
        return mvc.perform(post("/api/v1/admin/email-deliveries/{id}/retry", target)
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"attemptCount\":" + attempts + "}"));
    }

    /** 면접 ID 대신 발송과 운영자 ID를 바인딩해 조치 결과를 검증한다. */
    private int count(String sql, UUID... ids) {
        return db.queryForObject(sql, Integer.class, (Object[]) ids);
    }

    /** 두 운영자 요청이 겹치고 발송 선점과 중복 요청이 다시 겹쳐도 전송과 감사 기록은 한 건이다. */
    @Test
    void concurrentRetriesCommitOneReservationAndOneAuditEvent() throws Exception {
        Runnable request = () -> transactions.requestRetry(operator, delivery, 4);
        assertThat(race(request, request)).containsOnly(true);
        assertThat(count("""
                select count(*) from audit_event where actor_id=? and target_type='NOTIFICATION_DELIVERY'
                  and target_id=? and action='REQUEST_EMAIL_RETRY' and result='SUCCESS'
                """, operator.id(), delivery)).isOne();
        assertThat(count("""
                select count(*) from notification_delivery where id=? and delivery_state='PENDING'
                  and attempt_count=4 and lease_until is null and next_attempt_at is not null
                """, delivery)).isOne();
        verifyNoInteractions(sender);
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(Result.ACCEPTED);
        // 중복 요청은 선점 전에는 기존 예약을, 선점 후에는 상태 충돌을 돌려줄 수 있다.
        var outcomes = race(() -> dispatch.run(SINCE, 100), request);
        assertThat(outcomes.getFirst()).isTrue();
        assertThat(count("select count(*) from audit_event where target_id=?", delivery)).isOne();
        assertThat(count("""
                select count(*) from notification_delivery where id=? and delivery_state='SENT'
                and attempt_count=5 and last_error_code is null
                """, delivery)).isOne();
        verify(sender).send(eq(address(teacher)), anyString(), anyString());
        assertThatThrownBy(request::run).isInstanceOf(BusinessException.class);
    }

    /** 업무 트랜잭션이 취소되면 예약과 감사 기록이 함께 사라진다. */
    @Test
    void rollsBackRetryWithAudit() {
        tx.executeWithoutResult(status -> {
            transactions.requestRetry(operator, delivery, 4);
            assertThat(count("select count(*) from audit_event where target_id=?", delivery)).isOne();
            status.setRollbackOnly();
        });
        assertThat(count("select count(*) from audit_event where target_id=?", delivery)).isZero();
        assertThat(count("select count(*) from notification_delivery where id=? and delivery_state='FAILED'",
                delivery)).isOne();
    }

    /** 한 번 요청하면 한 번만 더 시도한다. 선점 중인 행이나 이후의 실패에 이전 요청을 적용하지 않는다. */
    @Test
    void rejectsStaleRequestAndRequiresAnotherDecisionAfterTemporaryFailure() throws Exception {
        String auth = bearer(operator.id());
        retry(auth, UUID.randomUUID(), 4).andExpect(status().isNotFound());
        retry(auth, delivery, 3).andExpect(status().isConflict());
        retry(auth, delivery, 4).andExpect(status().isAccepted());
        retry(auth, delivery, 4).andExpect(status().isAccepted());
        var attempt = transactions.prepare(delivery, SINCE).orElseThrow();
        retry(auth, delivery, 4).andExpect(status().isConflict());
        transactions.finish(attempt.claim(), Result.TEMPORARY_FAILURE);
        retry(auth, delivery, 4).andExpect(status().isConflict());
        assertThat(count("""
                select count(*) from notification_delivery where id=? and delivery_state='FAILED'
                    and attempt_count=5 and last_error_code='RETRY_EXHAUSTED' and next_attempt_at is null
                """, delivery)).isOne();
        retry(auth, delivery, 5).andExpect(status().isAccepted());
        assertThat(count("select count(*) from audit_event where target_id=?", delivery)).isEqualTo(2);
    }

    /** 접수가 불명확하거나 이미 성공했을 수 있는 기록과 알림 발송 시작 전 기록을 되살리지 않는다. */
    @Test
    void refusesUnsafeFailuresAndOlderBacklog() throws Exception {
        String auth = bearer(operator.id());
        for (String code : new String[]{"SMTP_REJECTED", "ACCEPTANCE_UNKNOWN", "SMTP_TEMPORARY", "OTHER"}) {
            db.update("update notification_delivery set last_error_code=? where id=?", code, delivery);
            retry(auth, delivery, 4).andExpect(status().isConflict());
        }
        db.update("""
                update notification_delivery set last_error_code='RETRY_EXHAUSTED', provider_message_id='receipt'
                where id=?
                """, delivery);
        retry(auth, delivery, 4).andExpect(status().isConflict());
        db.update("update notification_delivery set provider_message_id=null, created_at=? where id=?",
                Timestamp.from(SINCE.minusSeconds(1)), delivery);
        retry(auth, delivery, 4).andExpect(status().isConflict());
        assertThat(count("select count(*) from audit_event where target_id=?", delivery)).isZero();
    }

    /** 재예약을 받기 전과 예약 후 실제 전송 직전에 모두 수신 설정을 확인한다. */
    @Test
    void checksEligibilityAgainWhenSending() throws Exception {
        var auth = bearer(operator.id());
        db.update("update account set notify_interview_change=false where id=?", teacher);
        retry(auth, delivery, 4).andExpect(status().isConflict());
        db.update("update account set notify_interview_change=true where id=?", teacher);
        retry(auth, delivery, 4).andExpect(status().isAccepted());
        db.update("update account set notify_email=false where id=?", teacher);
        assertThat(transactions.prepare(delivery, SINCE)).isEmpty();
        assertThat(count("select count(*) from notification_delivery where id=? and delivery_state='SKIPPED'",
                delivery)).isOne();
        verifyNoInteractions(sender);
    }

    /** 선택을 마친 뒤에는 같은 선택 요청을 운영자도 다시 보내지 못한다. */
    @Test
    void refusesObsoleteInterviewRequest() throws Exception {
        var slot = db.queryForObject("select id from interview_slot where case_id=? order by start_at limit 1",
                UUID.class, id);
        decisions.select(instructor(), id, 1, slot);
        retry(bearer(operator.id()), delivery, 4).andExpect(status().isConflict());
    }

    /** 야간 추천은 한국 시각 다음 9시에 예약하고, 그 시각에 기한이 끝나면 예약하지 않는다. */
    @Test
    void respectsQuietHoursAndExpiry() {
        var jobId = open();
        assertThat(batch.fill(jobId)).isOne();
        var match = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, jobId);
        var recommendation = failRequest(match, "NEW_MATCH");
        var night = Instant.now().atZone(ZoneId.of("Asia/Seoul")).toLocalDate().plusDays(1)
                .atTime(1, 0).atZone(ZoneId.of("Asia/Seoul"));
        var morning = night.plusHours(8).toInstant();
        doReturn(night.toInstant()).when(clock).instant();
        db.update("update match_round set expires_at=? where case_id=?", Timestamp.from(morning), match);
        assertThatThrownBy(() -> transactions.requestRetry(operator, recommendation, 4))
                .isInstanceOf(BusinessException.class);
        db.update("update match_round set expires_at=? where case_id=?", Timestamp.from(morning.plusSeconds(1)), match);
        transactions.requestRetry(operator, recommendation, 4);
        assertThat(db.queryForObject("select next_attempt_at from notification_delivery where id=?",
                Timestamp.class, recommendation)).isEqualTo(Timestamp.from(morning));
    }
}
