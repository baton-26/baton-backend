package baton.batonback.matching.application.command;

import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.matching.application.query.InterviewAccess;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase.Current;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 모든 면접 변경에서 강사 프로필, 매칭, 일정의 잠금 순서와 자격 확인을 일치시킨다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class InterviewLock {

    private final MatchRepository matches;
    private final RecommendationInstructors instructors;
    private final InterviewSchedules schedules;
    private final InterviewAccess access;
    private final Clock clock;

    /** 같은 트랜잭션에서만 사용할 현재 일정과 소유 학원이다. */
    record Locked(Current current, InterviewSchedule schedule, UUID academy) {}

    /** 일정 조율과 정보 공개는 현재 승인된 학원에만 허용한다. */
    public Locked acquire(CurrentUser user, UUID id) {
        return acquire(user, id, false);
    }

    /** 기존 약속 취소에 한해 학원 재검수 중에도 양쪽의 참여 자격을 확인한다. */
    public Locked forCancellation(CurrentUser user, UUID id) {
        return acquire(user, id, true);
    }

    /** 제3자를 먼저 거른 뒤 잠금 대기 중의 취소·재추천과 자격 변경을 검사한다. */
    private Locked acquire(CurrentUser user, UUID id, boolean cancellation) {
        if (!"OWNER".equals(user.role()) && !"INSTRUCTOR".equals(user.role())) {
            throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        }
        var teacher = matches.participantInstructor(id, user.id())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        if (!instructors.lock(teacher)) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var current = matches.lockCurrent(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var match = current.match();
        user.require(user.id().equals(match.owner()) ? "OWNER" : "INSTRUCTOR");
        var permission = access.scheduleAccess(match, clock.instant());
        if (permission == null || (permission.underReview() && !cancellation)) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        var schedule = schedules.current(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));
        return new Locked(current, schedule, permission.academyId());
    }
}
