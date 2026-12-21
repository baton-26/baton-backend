package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.port.MatchHistory;
import baton.batonback.matching.domain.policy.PreviousMatch;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 공고·강사 고유 제약을 활용해 각 조합의 최신 상태만 가져온다. */
@Repository
@RequiredArgsConstructor
class JpaMatchHistory implements MatchHistory {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public Map<UUID, PreviousMatch> previous(UUID job, Collection<UUID> candidates) {
        if (candidates.isEmpty()) return Map.of();
        List<?> rows = em.createNativeQuery("""
                select instructor_id, close_reason, closed_at from match_case
                where job_request_id = :job and instructor_id in (:ids)
                """, PreviousMatch.class).setParameter("job", job).setParameter("ids", candidates).getResultList();
        return rows.stream().map(PreviousMatch.class::cast)
                .collect(Collectors.toMap(PreviousMatch::instructor, Function.identity()));
    }
}
