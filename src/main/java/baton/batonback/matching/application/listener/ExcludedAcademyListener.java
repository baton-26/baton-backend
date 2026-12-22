package baton.batonback.matching.application.listener;

import baton.batonback.academy.api.AcademyChanged;
import baton.batonback.academy.api.RecommendationAcademies;
import baton.batonback.instructor.api.AcademyExcluded;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 강사 프로필을 잠근 트랜잭션에서 해당 학원과의 진행 건 및 남아 있는 동의를 정리한다. */
@Component
@RequiredArgsConstructor
class ExcludedAcademyListener {

    private final RecommendationAcademies academies;
    private final RecommendationInstructors instructors;
    private final RecommendationJobs jobs;
    private final MatchRepository matches;
    private final RecommendationResponses responses;

    /** 제외 사실은 상대방에게 전달하지 않는다. 종료된 매칭의 복원은 하지 않는다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void excluded(AcademyExcluded event) {
        closeExcluded(event.instructorId());
    }

    /** 학원 소재지, 이름 또는 전화번호가 달라져 기존 제외 등록과 새로 일치하는 경우도 처리한다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    @Order(0)
    public void changed(AcademyChanged event) {
        var school = academies.find(event.academyId()).orElse(null);
        if (school == null) return;
        var ids = matches.instructorsForExclusion(jobs.jobsOf(event.academyId()));
        var excluded = instructors.excluded(ids, school.sameNameAndDistrict(), school.sameContact());
        for (var id : ids) {
            if (excluded.contains(id) && instructors.lock(id)) closeExcluded(id);
        }
    }

    /** 강사 행을 잠근 뒤 매칭 순서대로 제외 여부를 다시 대조한다. */
    private void closeExcluded(UUID id) {
        for (var target : matches.exclusionTargets(id)) {
            var school = academies.find(jobs.academyOf(target.job())).orElse(null);
            if (school == null || instructors.excluded(List.of(id),
                    school.sameNameAndDistrict(), school.sameContact()).isEmpty()) continue;
            responses.exclude(target.id());
        }
    }
}
