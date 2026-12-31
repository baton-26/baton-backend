package baton.batonback.job.infrastructure.query;

import baton.batonback.job.application.query.JobOpening;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.job.infrastructure.persistence.JobMapper;
import baton.batonback.job.infrastructure.persistence.JobRequestJpaEntity;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 마감 정리 작업이 늦더라도 공고의 실제 마감 시각을 기준으로 조회한다. */
@Repository
@RequiredArgsConstructor
class JpaRecommendationJobs implements RecommendationJobs {

    private final EntityManager em;
    private final JobMapper mapper;

    /** 일시 중지한 공고는 재개할 수 있어 제외한다. */
    @Override
    public Set<UUID> closedJobs(List<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        return Set.copyOf(em.createQuery("select j.id from JobRequestJpaEntity j where j.id in :ids and j.status=CLOSED",
                UUID.class).setParameter("ids", ids).getResultList());
    }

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
        return Optional.of(JobOpening.from(job));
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

    /** 상태와 무관하게 해당 매칭이 참조하는 공고를 읽는다. */
    @Override
    public Opening forChange(UUID id) {
        return JobOpening.from(mapper.read(em.find(JobRequestJpaEntity.class, id)));
    }

    /** 열린 매칭이 아직 없는 시점에도 공고 변경 도중 이전 조건으로 추천되지 않게 한다. */
    @Override
    public boolean share(UUID id) {
        return !em.createNativeQuery("select id from job_request where id = :id for share")
                .setParameter("id", id).getResultList().isEmpty();
    }
}
