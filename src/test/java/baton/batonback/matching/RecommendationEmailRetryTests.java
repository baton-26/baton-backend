package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.notification.application.command.EmailDispatch;
import baton.batonback.platform.NotificationMail;
import baton.batonback.platform.NotificationMail.Result;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 추천 메일이 밤사이 재시도될 때도 회차별 응답 기한과 수신자의 선택을 지킨다. */
class RecommendationEmailRetryTests extends RecommendationSupport {

    @Autowired private RecommendationBatch batch;
    @Autowired private RecommendationResponses responses;
    @Autowired private EmailDispatch dispatch;
    @MockitoBean private NotificationMail sender;
    @MockitoSpyBean private Clock clock;
    private final Instant since = Instant.now().minusSeconds(1);
    private UUID match;
    private UUID round;
    private Instant morning;

    /** 20시 59분 30초에 전송하면 첫 재시도 시각이 21시를 넘는다. 강사 한 명만 발송 대상이다. */
    @BeforeEach
    void recommend() {
        db.update("update account set notify_new_match=false where id=?", owner.id());
        assertThat(batch.fill(job)).isOne();
        match = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
        round = db.queryForObject("select id from match_round where case_id=?", UUID.class, match);
        var seoul = ZoneId.of("Asia/Seoul");
        var night = Instant.now().atZone(seoul).toLocalDate().atTime(21, 0).atZone(seoul);
        if (!night.minusSeconds(30).toInstant().isAfter(Instant.now())) night = night.plusDays(1);
        morning = night.plusHours(12).toInstant();
        doReturn(night.minusSeconds(30).toInstant()).when(clock).instant();
        when(sender.send(anyString(), anyString(), anyString()))
                .thenReturn(Result.TEMPORARY_FAILURE, Result.ACCEPTED);
    }

    /** 1분 뒤가 야간이면 다음 날 9시 전에는 시도하지 않는다. */
    @Test
    void movesRetryToOpeningTime() {
        dispatch.run(since, 20);
        check("PENDING", 1, morning);
        doReturn(morning.minusSeconds(1)).when(clock).instant();
        dispatch.run(since, 20);
        verify(sender).send(anyString(), anyString(), anyString());
        doReturn(morning).when(clock).instant();
        dispatch.run(since, 20);
        check("SENT", 2, null);
        verify(sender, times(2)).send(anyString(), anyString(), anyString());
    }

    /** 기한 정각은 응답할 수 없으므로 야간에 발생한 일시 실패도 다시 예약하지 않는다. */
    @Test
    void skipsWhenNextWindowIsExactlyTheDeadline() {
        db.update("update match_round set expires_at=? where id=?", Timestamp.from(morning), round);
        dispatch.run(since, 20);
        check("SKIPPED", 1, null);
        doReturn(morning).when(clock).instant();
        dispatch.run(since, 20);
        verify(sender).send(anyString(), anyString(), anyString());
    }

    /** SMTP 접수 도중 강사가 응답해도 이미 접수된 메일을 미발송으로 덮지 않는다. */
    @Test
    void preservesProviderResultDuringAnswer() {
        when(sender.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            responses.respond(instructor(), match, round, Intent.WANT);
            return Result.ACCEPTED;
        });
        dispatch.run(since, 20);
        check("SENT", 1, null);
        verify(sender).send(anyString(), anyString(), anyString());
    }

    /** 발송 도중 응답한 사람에게는 일시적으로 실패해도 더 이상 보낼 요청이 없다. */
    @Test
    void doesNotRescheduleAfterAnswer() {
        when(sender.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            responses.respond(instructor(), match, round, Intent.WANT);
            return Result.TEMPORARY_FAILURE;
        });
        dispatch.run(since, 20);
        check("SKIPPED", 1, null);
        verify(sender).send(anyString(), anyString(), anyString());
    }

    /** 해당 추천의 강사 발송 기록만 확인한다. */
    private void check(String state, int attempts, Instant next) {
        var row = db.queryForMap("""
                select d.* from notification n join notification_delivery d on n.id=d.notification_id
                where n.case_id=? and n.recipient_id=? and n.kind='NEW_MATCH'
                """, match, teacher);
        assertThat(row.get("delivery_state")).isEqualTo(state);
        assertThat(row.get("attempt_count")).isEqualTo(attempts);
        assertThat(row.get("next_attempt_at")).isEqualTo(next == null ? null : Timestamp.from(next));
        assertThat(row.get("lease_until")).isNull();
    }
}
