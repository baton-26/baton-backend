package baton.batonback.notification.application.schedule;

import baton.batonback.notification.application.command.EmailDispatch;
import baton.batonback.notification.application.command.EmailTransactions;
import baton.batonback.platform.ScheduledWork;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/** 운영자가 SES와 알림 발송을 모두 켜고 시작 시각을 지정한 경우에만 실행한다. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = {"baton.ses.enabled", "baton.notification.email.enabled"}, havingValue = "true")
class EmailScheduler {

    private final ScheduledWork scheduledWork;
    private final EmailDispatch dispatch;
    private final TaskExecutor executor;
    private final Instant since;

    /** 운영자 재예약과 동일한 가동 기준을 사용한다. */
    EmailScheduler(EmailDispatch dispatch, @Qualifier("notificationMailExecutor") TaskExecutor executor,
                   EmailTransactions.Activation activation, ScheduledWork scheduledWork) {
        this.scheduledWork = scheduledWork;
        this.dispatch = dispatch;
        this.executor = executor;
        this.since = activation.since();
    }

    /** 가동 기준을 재시작 시각으로 정하면 재시도할 건이 사라지므로 고정한 UTC 시각만 받는다. */
    @Bean
    static EmailTransactions.Activation notificationEmailActivation(
            @Value("${baton.notification.email.since}") String since) {
        return new EmailTransactions.Activation(Instant.parse(since));
    }

    /** SMTP 지연이 다른 정기 작업과 인증 링크 발송을 막지 않도록 별도 작업자 하나를 둔다. */
    @Bean(defaultCandidate = false)
    static ThreadPoolTaskExecutor notificationMailExecutor() {
        var pool = new ThreadPoolTaskExecutor();
        pool.setThreadNamePrefix("notification-email-");
        pool.setCorePoolSize(1);
        pool.setMaxPoolSize(1);
        pool.setQueueCapacity(0);
        pool.setWaitForTasksToCompleteOnShutdown(true);
        pool.setAwaitTerminationSeconds(20);
        return pool;
    }

    /** 앞 묶음이 아직 실행 중이면 중복 예약하지 않고 다음 주기에 다시 DB를 확인한다. */
    @Scheduled(fixedDelayString = "${baton.notification.email.delay:PT15S}")
    public void poll() {
        try {
            executor.execute(() -> scheduledWork.run(() -> dispatch.run(since, 20)));
        } catch (TaskRejectedException busy) {
            // 작업자 한 개가 이미 사용 중이거나 서버가 종료 중이다.
        }
    }
}
