package baton.batonback.matching.application.schedule;

import baton.batonback.account.api.PastWithdrawals;
import baton.batonback.matching.application.command.MatchRetention;
import baton.batonback.matching.application.command.MatchRetention.ResultPage;
import baton.batonback.notification.api.OperatorNotifications;
import baton.batonback.notification.api.OperatorNotifications.CleanupJob;
import baton.batonback.platform.ScheduledWork;
import baton.batonback.safety.api.ReportRetention;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.stubbing.Answer;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.event.EventListener;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** DB를 다시 조회하는 감시 작업 없이 실제 실행에서만 결과를 남기는지 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class PrivacySchedulerTests {

    private static final Instant NOW = Instant.parse("2027-01-01T18:00:00Z");
    private final PastWithdrawals withdrawals = mock(PastWithdrawals.class);
    private final MatchRetention matches = mock(MatchRetention.class);
    private final ReportRetention reports = mock(ReportRetention.class);
    private final OperatorNotifications notifications = mock(OperatorNotifications.class);
    private final ScheduledWork owner = mock(ScheduledWork.class);
    private final PrivacyMonitor monitor = new PrivacyMonitor(Clock.fixed(NOW, ZoneOffset.UTC), notifications);
    private final PrivacyScheduler scheduler = new PrivacyScheduler(owner, monitor, withdrawals, matches, reports);

    /** 인계 여부는 ScheduledWorkTests에서 다루고 여기서는 담당 인스턴스의 동작만 검사한다. */
    @BeforeEach
    void activate() {
        Answer<Void> active = call -> {
            call.getArgument(0, Runnable.class).run();
            return null;
        };
        doAnswer(active).when(owner).onActivation(any());
        doAnswer(active).when(owner).run(any());
    }

    /** 서버 시간대와 무관하게 서울 새벽 3시에 한 번만 실행하고 탈퇴 건은 기동 이벤트에만 연결한다. */
    @Test
    void schedulesOnlyDailyExpiry() throws ReflectiveOperationException {
        var type = PrivacyScheduler.class;
        assertThat(Arrays.stream(type.getDeclaredMethods()).filter(m -> m.isAnnotationPresent(Scheduled.class)))
                .extracting(m -> m.getName()).containsExactly("expireDaily");
        var schedule = type.getMethod("expireDaily").getAnnotation(Scheduled.class);
        var cron = CronExpression.parse(new MockEnvironment().resolveRequiredPlaceholders(schedule.cron()));
        var before = NOW.minusSeconds(1).atZone(ZoneId.of(schedule.zone()));
        assertThat(cron.next(before)).isEqualTo(before.plusSeconds(1));
        assertThat(cron.next(before.plusSeconds(1))).isEqualTo(before.plusDays(1).plusSeconds(1));
        assertThat(type.getMethod("eraseWithdrawals").getAnnotation(EventListener.class).value())
                .containsExactly(ApplicationReadyEvent.class);
    }

    /** 탈퇴 대기 0명은 성공이며 이후 새벽 정리에서는 회원을 다시 찾지 않는다. */
    @Test
    void zeroIsSuccessAndNeverPollsWithdrawals(CapturedOutput output) {
        when(matches.expireResults(null)).thenReturn(new ResultPage(0, null));
        scheduler.eraseWithdrawals();
        scheduler.expireDaily();
        scheduler.expireDaily();
        verify(withdrawals).erasePending();
        verifyNoMoreInteractions(withdrawals);
        verifyNoInteractions(notifications);
        assertThat(output.getAll()).contains("성공 job=withdrawals", "processed=0");
    }

    /** 신고로 보존한 첫 페이지가 0건이어도 다음 페이지를 읽고 실제 변경만 기록한다. */
    @Test
    void continuesAfterHeldPage(CapturedOutput output) {
        var cursor = UUID.randomUUID();
        when(matches.expireResults(null)).thenReturn(new ResultPage(0, cursor));
        when(matches.expireResults(cursor)).thenReturn(new ResultPage(3, null));
        scheduler.expireDaily();
        verify(matches).expireResults(cursor);
        assertThat(output.getAll()).contains("성공 job=match-results", "processed=3").doesNotContain(cursor.toString());
        verifyNoInteractions(notifications);
    }

    /** 두 번째 묶음과 알림 저장까지 실패해도 커밋된 건수만 기록하고 나머지 정리는 계속한다. */
    @Test
    void isolatesFailureAndDoesNotLogPrivateValues(CapturedOutput output) {
        when(matches.expire()).thenReturn(100).thenThrow(new IllegalStateException("sensitive-account-value"));
        when(notifications.privacyCleanupFailed(CleanupJob.DISCLOSURES_AND_CONDITIONS, NOW))
                .thenThrow(new IllegalStateException("sensitive-error-text"));
        when(matches.expireResults(null)).thenReturn(new ResultPage(0, null));
        scheduler.expireDaily();
        verify(notifications).privacyCleanupFailed(CleanupJob.DISCLOSURES_AND_CONDITIONS, NOW);
        verifyNoMoreInteractions(notifications);
        verify(reports).expire();
        verify(matches).expireResults(null);
        assertThat(output.getAll()).contains("실패 job=disclosures-and-conditions", "processed=100",
                "알림 저장 실패", "성공 job=reports", "성공 job=match-results")
                .doesNotContain("sensitive-account-value", "sensitive-error-text", "성공 job=disclosures-and-conditions");
    }

    /** 같은 시각에 여러 작업이 실패해도 각 작업을 한 번씩 알리고 수신자 부재는 로그에 남긴다. */
    @Test
    void distinguishesFailuresEvenWithoutRecipients(CapturedOutput output) {
        when(withdrawals.erasePending()).thenThrow(new IllegalStateException());
        when(reports.expire()).thenThrow(new IllegalStateException());
        when(matches.expireResults(null)).thenThrow(new IllegalStateException());
        scheduler.eraseWithdrawals();
        scheduler.expireDaily();
        verify(notifications).privacyCleanupFailed(CleanupJob.WITHDRAWALS, NOW);
        verify(notifications).privacyCleanupFailed(CleanupJob.REPORTS, NOW);
        verify(notifications).privacyCleanupFailed(CleanupJob.MATCH_RESULTS, NOW);
        verifyNoMoreInteractions(notifications);
        assertThat(output.getAll()).contains("활성 운영자가 없습니다. job=withdrawals",
                "활성 운영자가 없습니다. job=reports", "활성 운영자가 없습니다. job=match-results");
    }
}
