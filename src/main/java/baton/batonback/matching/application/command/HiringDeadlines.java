package baton.batonback.matching.application.command;

import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.domain.matchcase.HiringRecords;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 기한 작업은 매칭별로 새 트랜잭션을 사용해 실패한 한 건만 다음에 다시 시도한다. */
@Service
@RequiredArgsConstructor
public class HiringDeadlines {

    private final InterviewViews views;
    private final OutcomeLock lock;
    private final HiringRecords records;
    private final HiringDecisions decisions;
    private final MatchNotifications notifications;
    private final Clock clock;

    @Value("${baton.matching.hiring-reminder-delay:P3D}")
    private Duration delay;

    /** 대상 조회와 매칭 잠금 뒤 검사에서 동일한 기간을 사용한다. */
    public Instant reminderCutoff(Instant now) {
        if (delay.isNegative() || delay.isZero()) throw new IllegalStateException("결과 알림 기간을 설정해야 합니다.");
        return now.minus(delay);
    }

    /** 현재도 대상인 채용만 기한에 확정하고, 아직 결정을 보류한 원장에게 한 번 안내한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void check(UUID id) {
        var parties = views.parties(id).orElse(null);
        if (parties == null) return;
        var locked = lock.acquire(parties);
        var current = locked.current();
        var now = clock.instant();
        if (!current.matched() || !locked.schedule().held()) return;
        if (current.hiring().due(now)) {
            decisions.autoConfirm(locked, now);
            return;
        }
        if (current.hiring().reminderDue(now, delay) && records.remind(id, now)) {
            notifications.interview(id, current.roundId(), parties.owner(), InterviewNotice.RESULT_RECORD_REQUEST, now);
        }
    }
}
