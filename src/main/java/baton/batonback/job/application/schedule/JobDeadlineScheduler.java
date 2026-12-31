package baton.batonback.job.application.schedule;

import baton.batonback.job.application.command.JobDeadlineSweep;
import baton.batonback.platform.ScheduledWork;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 이전 실행이 끝난 뒤 설정한 간격을 두고 다음 마감 처리를 요청한다. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "baton.job.auto-pause.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
class JobDeadlineScheduler {

    private final ScheduledWork scheduledWork;
    private final JobDeadlineSweep sweep;

    /** 여러 인스턴스가 동시에 호출해도 실제 작업은 DB 잠금을 얻은 한 곳에서만 수행한다. */
    @Scheduled(fixedDelayString = "${baton.job.auto-pause.delay:PT1M}")
    public void run() {
        scheduledWork.run(sweep::run);
    }
}
