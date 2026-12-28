package baton.batonback.job.infrastructure.query;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.job.api.OperatorJobs;
import baton.batonback.job.domain.JobChecks;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 공고당 한 행을 유지해 과목과 학년 수가 커서 페이지 크기에 영향을 주지 않게 한다. */
@Repository
@RequiredArgsConstructor
class JpaOperatorJobs implements OperatorJobs {

    private final EntityManager em;
    private final OwnedAcademies academies;

    /** {@inheritDoc} */
    @Override
    public List<Row> open(Integer publicNo, UUID cursor, Instant now, int limit) {
        return rows(null, publicNo, cursor, now, limit);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Row> findOpen(UUID id, Instant now) {
        return rows(id, null, null, now, 1).stream().findFirst();
    }

    /** 정지 후 재개한 공고는 마지막 재개 시각부터 대기 시간을 계산한다. */
    private List<Row> rows(UUID id, Integer publicNo, UUID cursor, Instant now, int limit) {
        String sql = """
                select j.id, j.public_no, j.academy_id, j.work_region_id, j.work_type,
                       j.pay_unit, j.pay_min, j.pay_max,
                       array(select subject_code from job_subject where job_request_id=j.id order by subject_code),
                       array(select grade_code from job_grade where job_request_id=j.id order by grade_code),
                       coalesce((select max(occurred_at) from job_event where job_request_id=j.id
                                 and event_type in ('OPENED','RESUMED')), j.created_at), j.closes_at
                from job_request j where j.status='OPEN' and j.closes_at > :now
                """;
        if (id != null) sql += " and j.id=:id";
        if (publicNo != null) sql += " and j.public_no=:number";
        if (cursor != null) sql += " and j.id>:cursor";
        var query = em.createNativeQuery(sql + " order by j.id").setParameter("now", now).setMaxResults(limit);
        if (id != null) query.setParameter("id", id);
        if (publicNo != null) query.setParameter("number", publicNo);
        if (cursor != null) query.setParameter("cursor", cursor);
        List<?> result = query.getResultList();
        return result.stream().map(Object[].class::cast).map(this::toRow).toList();
    }

    /** 하위 조건은 정렬한 코드 배열만 전달한다. */
    private Row toRow(Object[] row) {
        return new Row((UUID) row[0], (int) row[1], (UUID) row[2], (String) row[3], (String) row[4],
                (String) row[5], (long) row[6], (long) row[7], List.of((String[]) row[8]), List.of((String[]) row[9]),
                (Instant) row[10], (Instant) row[11]);
    }

    /** {@inheritDoc} */
    @Override
    public Map<UUID, Integer> publicNumbers(List<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return em.createQuery("select j.id, j.publicNo from JobRequestJpaEntity j where j.id in :ids", Object[].class)
                .setParameter("ids", ids).getResultList().stream()
                .collect(Collectors.toMap(row -> (UUID) row[0], row -> (Integer) row[1]));
    }

    /** {@inheritDoc} */
    @Override
    public Optional<UUID> idOf(int publicNo) {
        return Optional.ofNullable(em.createQuery("select j.id from JobRequestJpaEntity j where j.publicNo=:number",
                UUID.class).setParameter("number", publicNo).getSingleResultOrNull());
    }

    /** 초안에는 운영 이력을 만들 수 없다. */
    private Optional<UUID> academy(UUID jobId) {
        return Optional.ofNullable(em.createQuery("""
                select j.academyId from JobRequestJpaEntity j where j.id=:id and j.status <> DRAFT
                """, UUID.class).setParameter("id", jobId).getSingleResultOrNull());
    }

    /** {@inheritDoc} */
    @Override
    public Optional<UUID> ownerOfPublished(UUID jobId) {
        return academy(jobId).map(academies::ownerOf);
    }

    /** 공고 작성과 동일한 익명성 검사를 사용하고 학원명은 호출자에게 반환하지 않는다. */
    @Override
    public UUID noticeOwner(UUID jobId, String message) {
        var academyId = academy(jobId).orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var owner = academies.ownerOf(academyId);
        var rules = academies.forWrite(owner, academyId);
        JobChecks.anonymous("message", message, 1000, rules.containsName());
        return owner;
    }

    /** {@inheritDoc} */
    @Override
    public List<Event> history(UUID id, int limit) {
        List<?> rows = em.createNativeQuery("""
                select event_type, occurred_at from job_event where job_request_id=:id
                order by occurred_at desc, id desc
                """).setParameter("id", id).setMaxResults(limit).getResultList();
        return rows.stream().map(Object[].class::cast)
                .map(row -> new Event((String) row[0], (Instant) row[1])).toList();
    }
}
