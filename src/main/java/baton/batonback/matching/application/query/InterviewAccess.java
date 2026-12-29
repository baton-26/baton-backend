package baton.batonback.matching.application.query;

import baton.batonback.academy.api.RecommendationAcademies;
import baton.batonback.account.api.RecommendationAccounts;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.safety.api.ConnectionRestrictions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 면접 조회·후보 제시·만료 안내에 공통으로 적용할 현재 이용 자격을 확인한다. */
@Component
@RequiredArgsConstructor
public class InterviewAccess {

    private final RecommendationJobs jobs;
    private final RecommendationAcademies academies;
    private final RecommendationInstructors instructors;
    private final RecommendationAccounts accounts;
    private final ConnectionRestrictions restrictions;

    /** 모듈별 검사를 위해 필요한 번호만 모은다. 응답에는 포함하지 않는다. */
    public record Parties(UUID caseId, UUID job, UUID owner, UUID instructor) {}

    /** 재검수 중에는 기존 일정을 확인하고 취소할 수 있다. 학원 ID는 내부에서만 쓴다. */
    public record Permission(UUID academyId, boolean underReview) {}

    /** 매칭을 잠근 뒤 승인된 학원만 일정 변경과 정보 공개를 진행한다. */
    public UUID approvedAcademy(MatchCase match, Instant now) {
        var permission = scheduleAccess(match, now);
        return permission == null || permission.underReview() ? null : permission.academyId();
    }

    /** 잠금 이후에도 취소와 조회는 같은 자격 기준을 사용한다. */
    public Permission scheduleAccess(MatchCase match, Instant now) {
        var parties = new Parties(match.id(), match.jobId(), match.owner(), match.instructor());
        return schedules(match.owner(), List.of(parties), now).get(match.id());
    }

    /** 한 화면에서 계정·차단·제재를 묶어서 확인하고 같은 공고와 학원은 한 번만 대조한다. */
    Map<UUID, Permission> schedules(UUID viewer, List<Parties> parties, Instant now) {
        if (parties.isEmpty()) return Map.of();
        var owners = accounts.activeOwners(parties.stream().map(Parties::owner).distinct().toList());
        var teachers = accounts.activeInstructors(parties.stream().map(Parties::instructor).distinct().toList());
        var members = new ArrayList<>(owners);
        members.addAll(teachers);
        var suspended = restrictions.suspended(members, now);
        var blocked = restrictions.blocked(viewer, members, now);
        Map<UUID, UUID> schools = new HashMap<>();
        var groups = parties.stream()
                .filter(p -> viewer.equals(p.owner()) || viewer.equals(p.instructor()))
                .filter(p -> owners.contains(p.owner()) && teachers.contains(p.instructor()))
                .filter(p -> !suspended.contains(p.owner()) && !suspended.contains(p.instructor()))
                .filter(p -> !blocked.contains(p.owner()) && !blocked.contains(p.instructor()))
                .collect(Collectors.groupingBy(p -> schools.computeIfAbsent(p.job(), jobs::academyOf)));

        Map<UUID, Permission> result = new HashMap<>();
        groups.forEach((id, group) -> {
            var school = academies.find(id).orElse(null);
            if (school == null || (!school.approved() && !school.reviewPending())) return;
            var excluded = instructors.excluded(group.stream().map(Parties::instructor).distinct().toList(),
                    school.sameNameAndDistrict(), school.sameContact());
            for (var p : group) {
                if (school.owner().equals(p.owner()) && !excluded.contains(p.instructor())) {
                    result.put(p.caseId(), new Permission(id, school.reviewPending()));
                }
            }
        });
        return result;
    }
}
