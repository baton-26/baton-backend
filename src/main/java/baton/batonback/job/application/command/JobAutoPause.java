package baton.batonback.job.application.command;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.job.application.port.JobDeadlines;
import baton.batonback.job.domain.JobDeadline;
import baton.batonback.job.domain.JobRepository;
import baton.batonback.notification.api.JobNotifications;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 공고 한 건의 상태·이력·알림을 다른 공고와 독립적으로 커밋한다. */
@Service
@RequiredArgsConstructor
public class JobAutoPause {

    private final JobDeadlines deadlines;
    private final JobRepository jobs;
    private final OwnedAcademies academies;
    private final JobNotifications notifications;
    private final Clock clock;

    /** 원장이 먼저 마감이나 상태를 바꿨으면 이력도 알림도 만들지 않는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean pause(JobDeadline job) {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var event = job.autoPause(now);
        if (event.isEmpty() || !deadlines.pauseIfCurrent(job, now)) {
            return false;
        }
        var paused = event.orElseThrow();
        jobs.record(paused);
        notifications.autoPaused(academies.ownerOf(job.academyId()), job.id(), paused.id(), now);
        return true;
    }
}
