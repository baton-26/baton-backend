package baton.batonback.matching.application.query;

import baton.batonback.academy.api.RecommendationAcademies;
import baton.batonback.academy.api.RecommendationAcademies.School;
import baton.batonback.account.api.RecommendationAccounts;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.job.api.RecommendationJobs.Opening;
import baton.batonback.matching.application.port.MatchHistory;
import baton.batonback.matching.domain.policy.ConditionMatch.Reason;
import baton.batonback.region.api.Regions;
import baton.batonback.safety.api.ConnectionRestrictions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 공고별 후보 탐색과 저장 직전 재검사에 같은 기준을 사용한다. */
@Service
@RequiredArgsConstructor
public class CandidateSelection {

    private final RecommendationJobs jobs;
    private final RecommendationAcademies academies;
    private final RecommendationInstructors instructors;
    private final RecommendationAccounts accounts;
    private final ConnectionRestrictions restrictions;
    private final Regions regions;
    private final MatchHistory history;
    private final Clock clock;

    @Value("${baton.matching.retry-after:P14D}")
    private Duration waiting;

    /** 모두 탈락한 묶음도 다음 페이지가 있을 수 있어 마지막으로 검사한 ID를 별도로 돌려준다. */
    public record Page(List<Candidate> candidates, UUID next) {}

    /** 한 페이지의 본문과 하위 조건은 같은 시점의 자료로 대조한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page page(UUID jobId, UUID cursor, int size) {
        var page = comparisons(jobId, cursor, size, clock.instant()).orElse(new Page(List.of(), null));
        return new Page(page.candidates().stream().filter(c -> c.comparison().eligible()).toList(), page.next());
    }

    /** 공개할 수 없는 관계는 먼저 제외하고, 필수 조건 충돌은 운영자가 비교할 수 있도록 남긴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Page> comparisons(UUID jobId, UUID cursor, int size, Instant now) {
        return jobs.findOpen(jobId, now).flatMap(job -> school(job, now).map(school -> {
            var ids = instructors.searching(job.subjects(), job.grades(), cursor, size);
            return new Page(compare(job, school, ids, now), ids.size() == size ? ids.getLast() : null);
        }));
    }

    /** 발급 후 과목이나 수강 대상이 바뀌면 목록과 마찬가지로 교집합이 없는 강사는 숨긴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Candidate> current(UUID jobId, UUID instructor, Instant now) {
        return jobs.findOpen(jobId, now).flatMap(job -> school(job, now)
                .flatMap(s -> compare(job, s, List.of(instructor), now).stream().findFirst()))
                .filter(c -> c.comparison().differences().stream()
                        .noneMatch(d -> d.reason() == Reason.NO_COMMON_TEACHING));
    }

    /** 강사와 기존 매칭을 잠근 다음 최신 조건으로 다시 계산한다. 버전이 달라지면 다음 선발에 맡긴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Candidate> recheck(Candidate expected) {
        return current(expected.job().id(), expected.instructor().id(), clock.instant())
                .filter(c -> c.owner().equals(expected.owner()) && c.job().version() == expected.job().version())
                .filter(c -> c.instructor().version() == expected.instructor().version())
                .filter(c -> c.comparison().eligible());
    }

    /** 승인 후 재검수를 받는 학원과 이용이 제한된 원장의 공고에는 추천하지 않는다. */
    private Optional<School> school(Opening job, Instant now) {
        return academies.find(job.academyId()).filter(School::approved)
                .filter(s -> accounts.activeOwner(s.owner()))
                .filter(s -> restrictions.suspended(List.of(s.owner()), now).isEmpty());
    }

    /** 개인 정보가 필요한 검사는 해당 모듈이 처리한다. 이전 매칭은 이번 후보들만 모아 읽는다. */
    private List<Candidate> compare(Opening job, School school, List<UUID> ids, Instant now) {
        if (ids.isEmpty()) return List.of();
        String district = regions.district(job.region());
        if (district == null || district.equals(job.region())) return List.of();
        var eligible = new HashSet<>(accounts.activeInstructors(ids));
        eligible.removeAll(restrictions.suspended(eligible, now));
        eligible.removeAll(restrictions.blocked(school.owner(), eligible, now));
        eligible.removeAll(instructors.excluded(eligible, school.sameNameAndDistrict(), school.sameContact()));
        if (eligible.isEmpty()) return List.of();

        var criteria = Candidate.criteria(job, district);
        var previous = history.previous(job.id(), eligible);
        var today = now.atZone(ZoneId.of("Asia/Seoul")).toLocalDate();
        var candidates = instructors.profiles(eligible, today).stream()
                .filter(p -> !previous.containsKey(p.id())
                        || previous.get(p.id()).permits(job.changedAt(), p.changedAt(), now, waiting))
                .map(p -> Candidate.compare(school.owner(), job, criteria, p))
                .collect(Collectors.toMap(c -> c.instructor().id(), Function.identity()));
        // 프로필의 IN 조회 순서는 보장되지 않으므로 PostgreSQL이 정렬한 탐색 순서를 복원한다.
        return ids.stream().filter(candidates::containsKey).map(candidates::get).toList();
    }
}
