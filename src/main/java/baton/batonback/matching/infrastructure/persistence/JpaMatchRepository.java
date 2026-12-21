package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 변경할 때만 매칭 행을 잠그며 정기 추천의 중복 실행은 별도 작업 잠금으로 막는다. */
@Repository
@RequiredArgsConstructor
class JpaMatchRepository implements MatchRepository {

    private final EntityManager em;
    private final MatchMapper mapper;

    /** 정기 작업의 트랜잭션이 끝나면 자동으로 풀린다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryStartSweep() {
        return Boolean.TRUE.equals(em.createNativeQuery("""
                select pg_try_advisory_xact_lock(hashtext('baton.matching'), hashtext('recommendations'))
                """).getSingleResult());
    }

    /** 면접 진행 후 결과 대기부터는 hiring_outcome에 UNDECIDED 등 결과 상태가 들어간다. */
    @Override
    public long occupied(UUID job) {
        return em.createQuery("""
                select count(m) from MatchCaseJpaEntity m where m.jobRequestId = :job
                  and (m.state = RESPONDING or (m.state = INTERVIEWING and m.hiringOutcome is null))
                """, Long.class).setParameter("job", job).getSingleResult();
    }

    /** 프로필을 먼저 잠근 호출자가 같은 쌍의 변경을 직렬화한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<MatchCase> lock(UUID job, UUID instructor) {
        var row = em.createQuery("""
                select m from MatchCaseJpaEntity m where m.jobRequestId = :job and m.instructorId = :instructor
                """, MatchCaseJpaEntity.class).setParameter("job", job).setParameter("instructor", instructor)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull();
        if (row == null) return Optional.empty();
        int last = em.createQuery("""
                select coalesce(max(r.roundNo), 0) from MatchRoundJpaEntity r where r.caseId = :id
                """, Integer.class).setParameter("id", row.id).getSingleResult();
        return Optional.of(mapper.read(row, last));
    }

    /** 신규 매칭 번호가 겹쳐도 트랜잭션을 실패시키지 않고 재시도할 수 있게 한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean save(Recommendation next, boolean first) {
        var match = next.match();
        if (first) {
            if (!insert(match)) return false;
        } else {
            mapper.reopen(em.find(MatchCaseJpaEntity.class, match.id()), next);
        }
        em.persist(mapper.round(next));
        event(match.id(), next.round().id(), "RECOMMENDED", "PARTIES", next.round().window().sentAt());
        return true;
    }

    /** 공고·강사 고유 제약과 익명 번호 고유 제약을 모두 DB에서 확인한다. */
    private boolean insert(MatchCase match) {
        return em.createNativeQuery("""
                insert into match_case (id, job_request_id, owner_id, instructor_id, match_no,
                    source, state, created_at, updated_at)
                values (:id, :job, :owner, :teacher, :number, 'SERVER', 'RESPONDING', :now, :now)
                on conflict do nothing
                """).setParameter("id", match.id()).setParameter("job", match.jobId())
                .setParameter("owner", match.owner()).setParameter("teacher", match.instructor())
                .setParameter("number", match.number()).setParameter("now", match.createdAt()).executeUpdate() == 1;
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> respondingJobs(UUID instructor) {
        return em.createQuery("""
                select m.jobRequestId from MatchCaseJpaEntity m
                where m.instructorId = :id and m.state = RESPONDING order by m.id
                """, UUID.class).setParameter("id", instructor).getResultList();
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> respondingInstructors(List<UUID> jobs) {
        if (jobs.isEmpty()) return List.of();
        return em.createQuery("""
                select distinct m.instructorId from MatchCaseJpaEntity m where m.jobRequestId in :jobs
                and m.state = RESPONDING order by m.instructorId
                """, UUID.class).setParameter("jobs", jobs).getResultList();
    }

    /** 응답 중인 매칭과 그 회차를 같은 시각으로 종료한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID closeExcluded(MatchCase closed, Instant now) {
        var round = em.createQuery("""
                select r from MatchRoundJpaEntity r where r.caseId = :id and r.closedAt is null
                """, MatchRoundJpaEntity.class).setParameter("id", closed.id()).getSingleResult();
        mapper.close(closed, em.find(MatchCaseJpaEntity.class, closed.id()), round, now);
        event(closed.id(), round.id, "EXCLUDED_AUTO_CLOSED", "OPERATOR_ONLY", now);
        return round.id;
    }

    /** 당사자에게 보이는 이력에는 회차 ID만 기록한다. */
    private void event(UUID id, UUID round, String type, String visibility, Instant now) {
        em.createNativeQuery("""
                insert into progress_event (id, case_id, event_type, visibility, occurred_at, details)
                values (:id, :caseId, :type, :visibility, :now, jsonb_build_object('roundId', cast(:round as uuid)))
                """).setParameter("id", UUID.randomUUID()).setParameter("caseId", id).setParameter("type", type)
                .setParameter("visibility", visibility).setParameter("now", now).setParameter("round", round).executeUpdate();
    }
}
