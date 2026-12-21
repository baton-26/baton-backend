package baton.batonback.matching.application.listener;

import baton.batonback.instructor.api.InstructorConditionsChanged;
import baton.batonback.instructor.api.SearchStarted;
import baton.batonback.job.api.RecruitmentOpened;
import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.Vacancy;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** 원래 업무가 커밋된 뒤에만 새 후보를 찾는다. 실패해도 원래 요청의 결과는 바뀌지 않는다. */
@Component
@Slf4j
@ConditionalOnProperty(name = "baton.matching.enabled", havingValue = "true", matchIfMissing = true)
class RecommendationTrigger {

    private final RecommendationBatch service;
    private final TaskExecutor executor;
    private final AtomicBoolean scanQueued = new AtomicBoolean();

    /** 가입 인증 메일 작업자와 분리한다. */
    RecommendationTrigger(RecommendationBatch service, @Qualifier("matchingExecutor") TaskExecutor executor) {
        this.service = service;
        this.executor = executor;
    }

    /** 모집 시작·재개는 변경된 공고 하나만 처리한다. */
    @TransactionalEventListener
    public void opened(RecruitmentOpened event) {
        submit(() -> service.fill(event.jobId()));
    }

    /** 구직 시작과 중요 조건 변경은 모든 공고의 후보 순위에 영향을 줄 수 있다. */
    @TransactionalEventListener(classes = {SearchStarted.class, InstructorConditionsChanged.class})
    public void refresh() {
        if (!scanQueued.compareAndSet(false, true)) return;
        // 이미 대기 중인 작업은 시작할 때 모든 변경을 다시 읽는다.
        if (!submit(() -> {
            scanQueued.set(false);
            service.sweep();
        })) {
            scanQueued.set(false);
        }
    }

    /** 응답 종료와 학원 제외 등으로 비워진 공고를 커밋 직후 보완한다. */
    @TransactionalEventListener
    public void freed(Vacancy event) {
        submit(() -> service.fill(event.jobId()));
    }

    /** 대기열이 가득 차거나 실행이 실패해도 정기 작업이 다시 확인한다. */
    private boolean submit(Runnable work) {
        try {
            executor.execute(() -> {
                try {
                    work.run();
                } catch (RuntimeException failed) {
                    log.warn("즉시 추천 실패. 정기 작업에서 다시 시도합니다. 유형={}", failed.getClass().getSimpleName());
                }
            });
            return true;
        } catch (TaskRejectedException busy) {
            log.warn("추천 대기열이 가득 차 정기 작업에서 보완합니다.");
            return false;
        }
    }
}
