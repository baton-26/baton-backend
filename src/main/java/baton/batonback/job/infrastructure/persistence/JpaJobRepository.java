package baton.batonback.job.infrastructure.persistence;

import baton.batonback.job.application.query.JobOpening;
import tools.jackson.databind.json.JsonMapper;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobRepository;
import baton.batonback.job.domain.JobRequest;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 공고의 행 버전으로 본문과 하위 조건을 한 번에 보호한다. */
@Repository
@RequiredArgsConstructor
class JpaJobRepository implements JobRepository {

    private final EntityManager em;
    private final JobMapper mapper;
    private final JsonMapper json;

    /** 마감 작업이나 채용 보고와 동시에 바뀐 공고는 최신 상태를 기준으로 처리한다. */
    @Override
    public List<JobRequest> lockRecruiting(List<UUID> academies) {
        if (academies.isEmpty()) return List.of();
        return em.createQuery("""
                select j from JobRequestJpaEntity j where j.academyId in :ids and j.status in (OPEN, PAUSED) order by j.id
                """, JobRequestJpaEntity.class).setParameter("ids", academies)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().stream().map(mapper::read).toList();
    }

    /** 소유권을 먼저 제한해야 다른 원장에게 모집 상태를 노출하지 않는다. */
    @Override
    public JobRequest get(UUID id, List<UUID> academyIds) {
        var row = em.createQuery("""
                select j from JobRequestJpaEntity j where j.id = :id and j.academyId in :academies
                """, JobRequestJpaEntity.class).setParameter("id", id).setParameter("academies", academyIds)
                .getSingleResultOrNull();
        if (row == null) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return mapper.read(row);
    }

    /** DB가 발급한 고유 번호를 같은 요청에서 돌려준다. */
    @Override
    public JobRequest add(JobRequest job) {
        var row = mapper.create(job);
        em.persist(row);
        em.flush();
        return mapper.read(row);
    }

    /** 본문 버전을 먼저 검사하며 실패하면 하위 조건의 변경도 함께 취소된다. */
    @Override
    public JobRequest update(JobRequest job) {
        var row = em.find(JobRequestJpaEntity.class, job.id());
        mapper.write(row, job);
        em.flush();
        return mapper.read(row);
    }

    /** 이력은 수정하거나 다시 불러오지 않으므로 별도 엔티티 없이 추가만 한다. */
    @Override
    public void record(JobEvent event) {
        em.createNativeQuery("""
                insert into job_event (id, job_request_id, actor_id, event_type, condition_version, occurred_at)
                values (:id, :job, :actor, :type, :version, :occurred)
                """).setParameter("id", event.id()).setParameter("job", event.jobRequestId())
                .setParameter("actor", event.actorId()).setParameter("type", event.type().name())
                .setParameter("version", event.conditionVersion()).setParameter("occurred", event.occurredAt())
                .executeUpdate();
    }

    /** 부모 행의 상태와 버전을 확인한 뒤 DB의 연쇄 삭제로 하위 조건을 지운다. */
    @Override
    public void delete(JobRequest job) {
        int count = em.createNativeQuery("""
                delete from job_request where id = :id and status = 'DRAFT' and row_version = :version
                """).setParameter("id", job.id()).setParameter("version", job.rowVersion()).executeUpdate();
        if (count == 0) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 하나만 찾아도 학원을 삭제할 수 없다. */
    @Override
    public boolean existsForAcademy(UUID academyId) {
        return !em.createQuery("select j.id from JobRequestJpaEntity j where j.academyId = :academy", UUID.class)
                .setParameter("academy", academyId).setMaxResults(1).getResultList().isEmpty();
    }

    /** 최초 잠금에서는 전체 공고를 읽지 않아 잠금 대기 전의 버전이 남지 않는다. */
    @Override
    public void lockForClosing(UUID id, UUID academy) {
        var locked = em.createQuery("""
                select j.id from JobRequestJpaEntity j where j.id=:id and j.academyId=:academy
                """, UUID.class).setParameter("id", id).setParameter("academy", academy)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull();
        if (locked == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
    }

    /** 본인 공고만 잠그고, 잠금 대기 중에 바뀐 버전도 확인할 수 있게 한다. */
    @Override
    public JobRequest lockOwned(UUID id, List<UUID> academyIds) {
        var row = em.createQuery("""
                select j from JobRequestJpaEntity j where j.id=:id and j.academyId in :academies
                """, JobRequestJpaEntity.class).setParameter("id", id).setParameter("academies", academyIds)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull();
        if (row == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        return mapper.read(row);
    }

    /** 식별자와 자유 입력 원문은 변경 사본에서 뺀다. */
    @Override
    public void recordRevision(JobRequest previous, JobRequest next, UUID owner) {
        var changes = json.createObjectNode();
        changes.set("before", anonymous(previous));
        changes.set("after", anonymous(next));
        em.createNativeQuery("""
                insert into job_event (id, job_request_id, actor_id, event_type, condition_version, changes, occurred_at)
                values (:id, :job, :owner, 'CONDITION_CHANGED', :version, cast(:changes as jsonb), :now)
                """).setParameter("id", UUID.randomUUID()).setParameter("job", next.id())
                .setParameter("owner", owner).setParameter("version", next.conditionVersion())
                .setParameter("changes", json.writeValueAsString(changes)).setParameter("now", next.updatedAt())
                .executeUpdate();
    }

    /** 공고 대조 값에서 저장용 참조를 제외한다. */
    private tools.jackson.databind.node.ObjectNode anonymous(JobRequest request) {
        tools.jackson.databind.node.ObjectNode data = json.valueToTree(JobOpening.from(request));
        data.remove("id");
        data.remove("academyId");
        return data;
    }
}
