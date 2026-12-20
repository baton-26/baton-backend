package baton.batonback.job.infrastructure.persistence;

import baton.batonback.job.application.port.JobDeadlines;
import baton.batonback.job.domain.JobDeadline;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 공고 목록을 잠그지 않고 PostgreSQL 작업 잠금과 조건부 변경으로 처리한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaJobDeadlines implements JobDeadlines {

    private final EntityManager em;

    /** 트랜잭션이 끝날 때 자동 해제되므로 커넥션 풀에 잠금이 남지 않는다. */
    @Override
    public boolean tryStart() {
        return Boolean.TRUE.equals(em.createNativeQuery("""
                select pg_try_advisory_xact_lock(hashtext('baton.job'), hashtext('auto-pause'))
                """).getSingleResult());
    }

    /** 앞쪽 공고의 상태가 바뀌어도 다음 페이지가 밀리지 않게 마지막 키에서 이어 간다. */
    @Override
    public List<JobDeadline> due(Instant cutoff, JobDeadline after, int limit) {
        String cursor = after == null ? "" : " and (j.closesAt, j.id) > (:lastTime, :lastId)";
        var query = em.createQuery("""
                select j.id, j.academyId, j.closesAt, j.conditionVersion, j.rowVersion
                from JobRequestJpaEntity j where j.status = OPEN and j.closesAt <= :cutoff
                """ + cursor + " order by j.closesAt, j.id", JobDeadline.class)
                .setParameter("cutoff", cutoff).setMaxResults(limit);
        if (after != null) {
            query.setParameter("lastTime", after.closesAt()).setParameter("lastId", after.id());
        }
        return query.getResultList();
    }

    /** 일괄 UPDATE에는 JPA의 버전 검사가 적용되지 않으므로 비교와 증가를 같은 문장에서 수행한다. */
    @Override
    public boolean pauseIfCurrent(JobDeadline job, Instant now) {
        return em.createNativeQuery("""
                update job_request set status = 'PAUSED', updated_at = :now, row_version = row_version + 1
                where id = :id and academy_id = :academy and status = 'OPEN' and row_version = :version
                  and closes_at = :deadline and closes_at <= :now
                """).setParameter("now", now).setParameter("id", job.id())
                .setParameter("academy", job.academyId())
                .setParameter("version", job.rowVersion()).setParameter("deadline", job.closesAt())
                .executeUpdate() == 1;
    }
}
