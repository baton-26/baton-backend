package baton.batonback.job.application.command;

import baton.batonback.academy.api.OwnerRestricted;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 원장 이용 제한 시 공고의 조건과 초안은 보존하고 모집만 멈춘다. */
@Component
@RequiredArgsConstructor
class RecruitmentRestrictions {

    private final JobRepository jobs;
    private final Clock clock;

    /** 최신 상태가 바뀐 공고만 수정하고 조치한 운영자를 이력에 남긴다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void stop(OwnerRestricted restriction) {
        for (var current : jobs.lockRecruiting(restriction.academies())) {
            var at = clock.instant().truncatedTo(ChronoUnit.MICROS);
            var next = current.pauseForRestriction(at);
            if (next == current) continue;
            var saved = jobs.update(next);
            jobs.record(JobEvent.recorded(saved, restriction.actor(), JobEvent.Type.PAUSED));
        }
    }
}
