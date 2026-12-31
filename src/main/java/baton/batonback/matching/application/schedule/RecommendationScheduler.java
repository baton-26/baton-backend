package baton.batonback.matching.application.schedule;

import baton.batonback.matching.application.command.InterviewDeadlineSweep;
import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.ResponseDeadlineSweep;
import baton.batonback.platform.ScheduledWork;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/** 즉시 처리 중 남은 빈자리는 주기적으로 다시 확인한다. */
@Component
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(name = "baton.matching.enabled", havingValue = "true", matchIfMissing = true)
class RecommendationScheduler {

    private final ScheduledWork scheduledWork;
    private final RecommendationBatch recommendations;
    private final ResponseDeadlineSweep deadlines;
    private final InterviewDeadlineSweep interviews;

    /** 추천 때문에 모집 요청과 인증 메일이 지연되지 않도록 별도 작업자 하나를 둔다. */
    @Bean(defaultCandidate = false)
    ThreadPoolTaskExecutor matchingExecutor() {
        var pool = new ThreadPoolTaskExecutor();
        pool.setThreadNamePrefix("recommendation-");
        pool.setCorePoolSize(1);
        pool.setMaxPoolSize(1);
        pool.setQueueCapacity(100);
        return pool;
    }

    /** 모집 대상 전체를 대조하는 작업과 별도 주기로 기한 안내와 무응답 종료를 확인한다. */
    @Scheduled(fixedDelayString = "${baton.matching.deadline-delay:PT1M}")
    public void checkDeadlines() {
        scheduledWork.run(deadlines::run);
    }

    /** 응답 기한과 같은 간격으로 면접 후보의 만료를 별도로 점검한다. */
    @Scheduled(fixedDelayString = "${baton.matching.deadline-delay:PT1M}")
    public void checkInterviewSlots() {
        scheduledWork.run(interviews::run);
    }

    /** 서버 간 중복은 DB에서 검사하며 한 번 끝난 뒤 다음 주기를 기다린다. */
    @Scheduled(fixedDelayString = "${baton.matching.delay:PT10M}")
    public void run() {
        scheduledWork.run(recommendations::sweep);
    }
}
