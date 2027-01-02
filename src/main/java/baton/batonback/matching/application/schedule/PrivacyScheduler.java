package baton.batonback.matching.application.schedule;

import baton.batonback.account.api.PastWithdrawals;
import baton.batonback.matching.application.command.MatchRetention;
import baton.batonback.notification.api.OperatorNotifications.CleanupJob;
import baton.batonback.platform.ScheduledWork;
import baton.batonback.safety.api.ReportRetention;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 과거 탈퇴 건은 기동 시 한 번, 시간이 지나며 만료되는 자료는 서울 시각 매일 새벽에 정리한다. */
@Component
@EnableScheduling
@RequiredArgsConstructor
public class PrivacyScheduler {

    private final ScheduledWork scheduledWork;
    private final PrivacyMonitor monitor;
    private final PastWithdrawals withdrawals;
    private final MatchRetention matches;
    private final ReportRetention reports;

    /** 작업 담당이 된 뒤에만 기존 탈퇴 건을 확인한다. 새 탈퇴는 탈퇴 요청 자체에서 파기한다. */
    @EventListener(ApplicationReadyEvent.class)
    public void eraseWithdrawals() {
        scheduledWork.onActivation(() -> monitor.drain(CleanupJob.WITHDRAWALS, withdrawals::erasePending));
    }

    /** 신고 참조를 먼저 정리해 보존 사유가 없어진 매칭도 같은 날 처리한다. */
    @Scheduled(cron = "${baton.privacy.cron:0 0 3 * * *}", zone = "Asia/Seoul")
    public void expireDaily() {
        scheduledWork.run(() -> {
            monitor.drain(CleanupJob.DISCLOSURES_AND_CONDITIONS, matches::expire);
            monitor.drain(CleanupJob.REPORTS, reports::expire);
            monitor.run(CleanupJob.MATCH_RESULTS, this::expireAllResults);
        });
    }

    /** 남겨야 할 매칭이 반복 선택되지 않도록 마지막으로 조회한 ID 뒤부터 읽는다. */
    private void expireAllResults(PrivacyMonitor.Progress progress) {
        UUID after = null;
        do {
            var page = matches.expireResults(after);
            progress.add(page.changed());
            after = page.next();
        } while (after != null);
    }
}
