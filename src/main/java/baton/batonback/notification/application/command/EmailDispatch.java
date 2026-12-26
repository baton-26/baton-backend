package baton.batonback.notification.application.command;

import baton.batonback.notification.domain.delivery.EmailDeliveries;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 업무 트랜잭션과 분리된 이메일 한 묶음을 순차 처리한다. */
@Service
@RequiredArgsConstructor
public class EmailDispatch {

    private static final Logger LOG = LoggerFactory.getLogger(EmailDispatch.class);
    private final EmailDeliveries deliveries;
    private final EmailTransactions transactions;
    private final Clock clock;

    /** 한 건의 선점·발송·완료가 끝나면 다음 건을 선점한다. 대기 중인 건의 처리 기한이 줄지 않는다. */
    @Transactional(propagation = Propagation.NEVER)
    public void run(Instant since, int limit) {
        for (var id : deliveries.due(clock.instant(), limit)) {
            try {
                transactions.prepare(id, since).ifPresent(attempt -> {
                    var result = attempt.send();
                    transactions.finish(attempt.claim(), result);
                });
            } catch (RuntimeException failure) {
                // 메일이나 계정 정보가 포함될 수 있는 원문과 스택은 남기지 않는다.
                LOG.warn("알림 메일 처리 중단. 예외 종류={}", failure.getClass().getSimpleName());
            }
        }
    }
}
