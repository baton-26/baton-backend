package baton.batonback.matching.application.listener;

import baton.batonback.academy.api.AcademyChanged;
import baton.batonback.academy.api.RecommendationAcademies;
import baton.batonback.instructor.api.AcademyExcluded;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.command.Vacancy;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.notification.api.MatchNotifications;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 제외 등록에서 이미 잠근 강사 프로필과 같은 트랜잭션으로 해당 학원의 응답 대기 건을 닫는다. */
@Component
@RequiredArgsConstructor
class ExcludedAcademyListener {

    private final RecommendationAcademies academies;
    private final RecommendationInstructors instructors;
    private final RecommendationJobs jobs;
    private final MatchRepository matches;
    private final MatchNotifications notifications;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 제외 사실은 상대방에게 전달하지 않는다. 종료된 매칭의 복원은 하지 않는다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void excluded(AcademyExcluded event) {
        closeExcluded(event.instructorId());
    }

    /** 학원 소재지, 이름 또는 전화번호가 달라져 기존 제외 등록과 새로 일치하는 경우도 처리한다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void changed(AcademyChanged event) {
        var school = academies.find(event.academyId()).orElse(null);
        if (school == null) return;
        var ids = matches.respondingInstructors(jobs.jobsOf(event.academyId()));
        var excluded = instructors.excluded(ids, school.sameNameAndDistrict(), school.sameContact());
        for (var id : ids) {
            if (excluded.contains(id) && instructors.lock(id)) closeExcluded(id);
        }
    }

    /** 강사 행을 잠근 뒤 매칭 순서대로 제외 여부를 다시 대조한다. */
    private void closeExcluded(UUID id) {
        for (var job : matches.respondingJobs(id)) {
            var school = academies.find(jobs.academyOf(job)).orElse(null);
            if (school == null || instructors.excluded(List.of(id),
                    school.sameNameAndDistrict(), school.sameContact()).isEmpty()) continue;
            var match = matches.lock(job, id).orElseThrow();
            if (match.state() != MatchCase.State.RESPONDING) continue;
            var now = clock.instant();
            UUID round = matches.closeExcluded(match.closeExcluded(), now);
            notifications.ended(match.id(), match.owner(), round, now);
            events.publishEvent(new Vacancy(job));
        }
    }
}
