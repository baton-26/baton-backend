package baton.batonback.matching.application.command;

import baton.batonback.academy.api.RecommendationAcademies;
import baton.batonback.account.api.RecommendationAccounts;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.safety.api.ConnectionRestrictions;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 이미 받은 추천에서 응답할 수 있는 관계인지 검사한다. 모집·구직 중지는 새 추천에만 적용한다. */
@Component
@RequiredArgsConstructor
class RecommendationAccess {

    private final RecommendationJobs jobs;
    private final RecommendationAcademies academies;
    private final RecommendationInstructors instructors;
    private final RecommendationAccounts accounts;
    private final ConnectionRestrictions restrictions;

    /** 학원 소유권과 양측 이용 상태를 현재 값으로 대조한다. 종료 사유는 상대에게 구분해 주지 않는다. */
    boolean allowed(MatchCase match, Instant now) {
        var school = academies.find(jobs.academyOf(match.jobId())).orElse(null);
        if (school == null || !match.owner().equals(school.owner())) return false;
        var teacher = List.of(match.instructor());
        if (!accounts.activeOwner(match.owner()) || accounts.activeInstructors(teacher).isEmpty()) return false;
        if (!restrictions.suspended(List.of(match.owner(), match.instructor()), now).isEmpty()
                || !restrictions.blocked(match.owner(), teacher, now).isEmpty()) return false;
        // 제외 때문에 이미 끝난 매칭도 일반 종료와 같은 결과를 준다.
        return match.state() == MatchCase.State.CLOSED
                || instructors.excluded(teacher, school.sameNameAndDistrict(), school.sameContact()).isEmpty();
    }
}
