package baton.batonback.academy.infrastructure.query;

import baton.batonback.academy.api.RecruitingApprovals;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 재검수 중인 기간은 추천을 기다린 시간에 포함하지 않는다. */
@Repository
@RequiredArgsConstructor
class JpaRecruitingApprovals implements RecruitingApprovals {

    private final EntityManager em;

    /** 검수 이력 없이 승인된 학원은 공고보다 앞선 학원 생성 시각을 하한으로 삼는다. */
    @Override
    public Map<UUID, Instant> approvedSince(Collection<UUID> academyIds) {
        if (academyIds.isEmpty()) return Map.of();
        List<?> rows = em.createNativeQuery("""
                select a.id, coalesce(max(v.reviewed_at), a.created_at)
                from academy a left join verification_case v on v.academy_id=a.id and v.status='APPROVED'
                where a.id in (:ids) and a.verification_status='APPROVED'
                group by a.id
                """).setParameter("ids", academyIds).getResultList();
        return rows.stream().map(Object[].class::cast)
                .collect(Collectors.toMap(row -> (UUID) row[0], row -> (Instant) row[1]));
    }
}
