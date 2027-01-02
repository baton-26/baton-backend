package baton.batonback.matching.application.schedule;

import baton.batonback.notification.api.OperatorNotifications;
import baton.batonback.notification.api.OperatorNotifications.CleanupJob;
import java.time.Clock;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 실행 결과만 집계한다. 별도의 조회 주기를 두거나 회원 번호와 예외 원문을 기록하지 않는다. */
@Component
@RequiredArgsConstructor
@Slf4j
class PrivacyMonitor {

    private final Clock clock;
    private final OperatorNotifications notifications;

    /** 실행마다 새 집계를 만들고 커밋에 성공해 반환된 건수만 더한다. */
    static final class Progress {
        private long count;

        /** 실패한 묶음 이전의 처리 실적은 유지한다. */
        void add(int changed) {
            count += changed;
        }
    }

    /** 파기하면 조회 대상에서 빠지는 작업은 한 묶음씩 트랜잭션을 끝내고 다음 묶음을 조회한다. */
    void drain(CleanupJob job, IntSupplier batch) {
        run(job, progress -> {
            int changed;
            while ((changed = batch.getAsInt()) > 0) {
                progress.add(changed);
            }
        });
    }

    /** 다른 작업의 실행을 막지 않도록 실패한 작업만 기록하고 알린다. */
    void run(CleanupJob job, Consumer<Progress> work) {
        var progress = new Progress();
        var started = clock.instant();
        try {
            work.accept(progress);
            log.info("개인정보 정리 성공 job={} started={} finished={} processed={}",
                    job.code(), started, clock.instant(), progress.count);
        } catch (RuntimeException failure) {
            var failed = clock.instant();
            log.error("개인정보 정리 실패 job={} started={} failed={} processed={} cause={}",
                    job.code(), started, failed, progress.count, failure.getClass().getSimpleName());
            try {
                if (notifications.privacyCleanupFailed(job, failed) == 0) {
                    log.error("개인정보 정리 실패 알림을 받을 활성 운영자가 없습니다. job={}", job.code());
                }
            } catch (RuntimeException unavailable) {
                log.error("개인정보 정리 실패 알림 저장 실패 job={} cause={}",
                        job.code(), unavailable.getClass().getSimpleName());
            }
        }
    }
}
