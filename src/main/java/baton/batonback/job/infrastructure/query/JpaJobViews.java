package baton.batonback.job.infrastructure.query;

import baton.batonback.job.application.query.JobViews;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.job.infrastructure.persistence.JobMapper;
import baton.batonback.job.infrastructure.persistence.JobRequestJpaEntity;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 학원 모듈이 허용한 ID 안에서 공고만 조회한다. */
@Repository
@RequiredArgsConstructor
class JpaJobViews implements JobViews {

    private final EntityManager em;
    private final JobMapper mapper;

    /** 목록에는 요약 필드만 투영하고 바뀌지 않는 고유 ID 순으로 페이지를 나눈다. */
    @Override
    public Slice<Summary> list(List<UUID> academyIds, JobStatus status, UUID cursor, int size) {
        String filter = status == null ? "" : " and j.status = :status";
        String after = cursor == null ? "" : " and j.id > :cursor";
        var query = em.createQuery("""
                select j.id, j.academyId, j.publicNo, j.title, j.status, j.boardVisible, j.closesAt, j.rowVersion, j.updatedAt
                from JobRequestJpaEntity j where j.academyId in :academies
                """ + filter + after + " order by j.id", Summary.class).setParameter("academies", academyIds);
        if (status != null) {
            query.setParameter("status", status);
        }
        if (cursor != null) {
            query.setParameter("cursor", cursor);
        }
        return Slice.from(query.setMaxResults(Slice.limit(size)).getResultList(), size, Summary::id);
    }

    /** 원장 본인의 상세 화면에서만 세 컬렉션을 불러온다. */
    @Override
    public Detail detail(List<UUID> academyIds, UUID id) {
        var row = em.createQuery("""
                select j from JobRequestJpaEntity j where j.id = :id
                and j.academyId in :academies
                """, JobRequestJpaEntity.class).setParameter("id", id).setParameter("academies", academyIds)
                .getSingleResultOrNull();
        if (row == null) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return mapper.view(row);
    }
}
