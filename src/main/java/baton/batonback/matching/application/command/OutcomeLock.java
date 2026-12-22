package baton.batonback.matching.application.command;

import baton.batonback.academy.api.RecommendationAcademies;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.query.InterviewAccess.Parties;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase.Current;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 이미 진행한 면접의 기록 권한과 향후 추천·상대 정보 열람 자격을 구분한다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class OutcomeLock {

    private final InterviewViews views;
    private final RecommendationJobs jobs;
    private final RecommendationAcademies schools;
    private final RecommendationInstructors instructors;
    private final MatchRepository matches;
    private final InterviewSchedules schedules;

    /** 잠금 이후의 최신 추천 회차와 일정이다. */
    record Locked(Current current, InterviewSchedule schedule) {}

    /** 원장은 해당 공고의 소유자여야 하며 운영자 대리 요청은 실제 운영자 ID로 기록한다. */
    public Parties reporter(CurrentUser user, UUID id) {
        boolean operator = "OPERATOR".equals(user.role());
        if (!operator) user.require("OWNER");
        return views.parties(id).filter(p -> operator || p.owner().equals(user.id()))
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
    }

    /** 강사 프로필과 매칭을 잠근 뒤 최초 조회한 당사자 및 학원 소유권을 대조한다. */
    public Locked acquire(Parties parties) {
        if (!instructors.lock(parties.instructor())) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var current = matches.lockCurrent(parties.caseId())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var match = current.match();
        if (!parties.owner().equals(match.owner()) || !parties.instructor().equals(match.instructor())
                || !parties.job().equals(match.jobId()) || schools.find(jobs.academyOf(match.jobId()))
                        .filter(s -> s.owner().equals(match.owner())).isEmpty()) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        var schedule = schedules.current(match.id())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));
        return new Locked(current, schedule);
    }
}
