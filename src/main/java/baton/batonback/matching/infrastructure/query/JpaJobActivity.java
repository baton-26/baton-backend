package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.JobActivity;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 추천 생성 시의 점유 기준을 공고 묶음에 적용한다. */
@Repository
@RequiredArgsConstructor
class JpaJobActivity implements JobActivity {

    private final EntityManager em;

    /** 면접 후 결과 확정이 늦어져도 이미 비운 자리의 대기 시각을 바꾸지 않는다. */
    @Override
    public Map<UUID, Counts> byJob(List<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        List<?> rows = em.createNativeQuery("""
                select m.job_request_id, count(*),
                       count(*) filter (where m.state='RESPONDING'
                           or (m.state='INTERVIEWING' and m.hiring_outcome is null and i.held_status is null)),
                       max(coalesce(i.held_recorded_at, m.closed_at))
                from match_case m left join interview i on i.case_id=m.id
                where m.job_request_id in (:ids) group by m.job_request_id
                """).setParameter("ids", ids).getResultList();
        return rows.stream().map(Object[].class::cast).collect(Collectors.toMap(row -> (UUID) row[0],
                row -> new Counts((long) row[1], (long) row[2], (Instant) row[3])));
    }
}
