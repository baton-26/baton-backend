package baton.batonback.matching.application.schedule;

import baton.batonback.account.api.PastWithdrawals;
import baton.batonback.matching.application.command.MatchRetention;
import baton.batonback.safety.api.ReportRetention;
import baton.batonback.platform.ScheduledWork;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 추천 설정과 무관하게 각 파기 작업을 독립 실행한다. 실패한 묶음은 다음 실행 때 다시 선택된다. */
@Component
@EnableScheduling
@RequiredArgsConstructor
class PrivacyScheduler {

    private static final String CRON = "${baton.privacy.cron:0 */5 * * * *}";
    private final ScheduledWork scheduledWork;
    private final PastWithdrawals withdrawals;
    private final MatchRetention matches;
    private final ReportRetention reports;

    /** 파기 기능을 도입하기 전에 탈퇴한 회원을 정리한다. */
    @Scheduled(cron = CRON)
    public void eraseWithdrawals() {
        scheduledWork.run(withdrawals::erasePending);
    }

    /** 연락처 공개 종료와 조건 파기를 수행한다. */
    @Scheduled(cron = CRON)
    public void expireMatches() {
        scheduledWork.run(matches::expire);
    }

    /** 한 번의 트랜잭션에 한 페이지의 잠금만 유지한다. */
    @Scheduled(cron = CRON)
    public void expireResults() {
        scheduledWork.run(this::expireAllResults);
    }

    /** 담당이 바뀌기 전에 시작한 페이지 순회는 마지막 페이지까지 마친다. */
    private void expireAllResults() {
        UUID after = null;
        do {
            after = matches.expireResults(after);
        } while (after != null);
    }

    /** 미처리 신고를 건드리지 않고 결정이 끝난 건만 정리한다. */
    @Scheduled(cron = CRON)
    public void expireReports() {
        scheduledWork.run(reports::expire);
    }
}
