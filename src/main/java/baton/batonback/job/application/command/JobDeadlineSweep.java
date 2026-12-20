package baton.batonback.job.application.command;

import baton.batonback.job.application.port.JobDeadlines;
import baton.batonback.job.domain.JobDeadline;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 작업 잠금은 이 트랜잭션에서 유지하고, 개별 공고의 처리는 별도 서비스에 위임한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class JobDeadlineSweep {

    private static final int PAGE_SIZE = 100;

    private final JobDeadlines deadlines;
    private final JobAutoPause autoPause;
    private final Clock clock;

    /** 한 번의 실행에서 동일한 공고를 재시도하지 않는다. 실패 건은 다음 주기에 다시 검사한다. */
    @Transactional
    public int run() {
        if (!deadlines.tryStart()) {
            return 0;
        }
        var cutoff = clock.instant();
        int count = 0;
        JobDeadline last = null;
        while (true) {
            var page = deadlines.due(cutoff, last, PAGE_SIZE);
            for (var job : page) {
                try {
                    if (autoPause.pause(job)) {
                        count++;
                    }
                } catch (RuntimeException failure) {
                    // 오류 원문에는 저장하려던 값이 포함될 수 있으므로 식별자와 오류 유형만 기록한다.
                    log.error("모집 자동 중지 실패. 공고 ID={}, 오류 유형={}", job.id(), failure.getClass().getSimpleName());
                }
            }
            if (page.size() < PAGE_SIZE) {
                return count;
            }
            last = page.getLast();
        }
    }
}
