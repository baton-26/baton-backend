package baton.batonback.job.infrastructure.query;

import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.job.infrastructure.persistence.JobMapper;
import baton.batonback.job.infrastructure.persistence.JobRequestJpaEntity;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 마감 정리 작업이 늦더라도 공고의 실제 마감 시각을 기준으로 조회한다. */
@Repository
@RequiredArgsConstructor
class JpaRecommendationJobs implements RecommendationJobs {

    private final EntityManager em;
    private final JobMapper mapper;

    /** {@inheritDoc} */
    @Override
    public List<UUID> openAfter(UUID cursor, Instant now, int limit) {
        var after = cursor == null ? "" : " and j.id > :cursor";
        var query = em.createQuery("""
                select j.id from JobRequestJpaEntity j where j.status = OPEN and j.closesAt > :now
                """ + after + " order by j.id", UUID.class).setParameter("now", now).setMaxResults(limit);
        if (cursor != null) query.setParameter("cursor", cursor);
        return query.getResultList();
    }

    /** 공고에서 검증한 코드와 숫자만 옮기고 학원명 등이 들어갈 수 있는 문구는 생략한다. */
    @Override
    public Optional<Opening> findOpen(UUID id, Instant now) {
        var row = em.createQuery("""
                select j from JobRequestJpaEntity j where j.id = :id and j.status = OPEN and j.closesAt > :now
                """, JobRequestJpaEntity.class).setParameter("id", id).setParameter("now", now).getSingleResultOrNull();
        if (row == null) return Optional.empty();
        var job = mapper.read(row);
        if (!job.details().missingFields().isEmpty()) return Optional.empty();
        var c = job.details().conditions();
        var slots = c.slots().stream().map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList();
        return Optional.of(new Opening(id, job.academyId(), job.conditionVersion(), job.conditionChangedAt(),
                job.details().closesAt(), c.subjects(), c.grades(), c.workType(), c.workRegionId(), slots,
                c.termType(), c.startOn(), c.startNegotiable(), c.endOn(), c.payUnit(), c.payMin(), c.payMax(),
                c.minCareerMonths(), c.extraDuties(), c.adjustments()));
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> jobsOf(UUID academyId) {
        return em.createQuery("select j.id from JobRequestJpaEntity j where j.academyId = :id", UUID.class)
                .setParameter("id", academyId).getResultList();
    }

    /** {@inheritDoc} */
    @Override
    public UUID academyOf(UUID jobId) {
        return em.createQuery("select j.academyId from JobRequestJpaEntity j where j.id = :id", UUID.class)
                .setParameter("id", jobId).getSingleResult();
    }
}
