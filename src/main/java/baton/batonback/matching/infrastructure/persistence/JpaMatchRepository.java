package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.application.query.JobActivity;
import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import baton.batonback.matching.domain.matchcase.MatchCase;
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
    private final JobActivity activity;

    /** 공고 또는 프로필을 먼저 중지한 상태에서 전체 매칭을 한 방향으로 잠근다. */
    @Override
    public List<UUID> restrictionTargets(UUID member) {
        return em.createQuery("""
                select m.id from MatchCaseJpaEntity m where (m.ownerId=:id or m.instructorId=:id)
                  and (m.state <> CLOSED or exists (select c.id from DisclosureJpaEntity c
                      where c.caseId=m.id and c.endedAt is null)) order by m.id
                """, UUID.class).setParameter("id", member).getResultList();
    }

    /** 원장이 다른 학원에서 올린 공고도 같은 계정이면 검사한다. */
    @Override
    public List<UUID> restrictionTargets(UUID owner, UUID instructor) {
        return em.createQuery("""
                select m.id from MatchCaseJpaEntity m where m.ownerId=:owner and m.instructorId=:instructor
                  and (m.state <> CLOSED or exists (select c.id from DisclosureJpaEntity c
                      where c.caseId=m.id and c.endedAt is null)) order by m.id
                """, UUID.class).setParameter("owner", owner).setParameter("instructor", instructor).getResultList();
    }

    /** 제한 사유는 노출하지 않고 일반 취소 이력만 보여 준다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void restrictInterview(UUID id, UUID round, Instant now) {
        var match = em.find(MatchCaseJpaEntity.class, id);
        match.state = MatchCase.State.CLOSED;
        match.closedAt = now;
        match.updatedAt = now;
        match.closeReason = "RESTRICTED";
        em.find(InterviewJpaEntity.class, id).state = "CANCELLED";
        event(id, round, "INTERVIEW_CANCELLED", "PARTIES", now);
    }

    /** 정기 작업의 트랜잭션이 끝나면 자동으로 풀린다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryStartSweep() {
        return Boolean.TRUE.equals(em.createNativeQuery("""
                select pg_try_advisory_xact_lock(hashtext('baton.matching'), hashtext('recommendations'))
                """).getSingleResult());
    }

    /** 면접을 진행한 직후에는 채용 결과가 비어 있어도 운영 조회와 똑같이 자리를 비운다. */
    @Override
    public long occupied(UUID job) {
        var counts = activity.byJob(List.of(job)).get(job);
        return counts == null ? 0 : counts.active();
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

    /** 제3자의 요청으로 다른 회원의 프로필을 잠그지 않는다. */
    @Override
    public Optional<UUID> participantInstructor(UUID matchId, UUID member) {
        return Optional.ofNullable(em.createQuery("""
                select m.instructorId from MatchCaseJpaEntity m where m.id=:id
                  and (m.ownerId=:member or m.instructorId=:member)
                """, UUID.class).setParameter("id", matchId).setParameter("member", member).getSingleResultOrNull());
    }

    /** 행 잠금을 얻고 나서 최신 회차를 읽어 대기 중 끝났거나 교체된 회차를 구분한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<MatchCase.Current> lockCurrent(UUID matchId) {
        var row = em.find(MatchCaseJpaEntity.class, matchId, LockModeType.PESSIMISTIC_WRITE);
        return latest(row);
    }

    /** 미리보기에서는 잠금을 획득하지 않는다. */
    @Override
    public Optional<MatchCase.Current> current(UUID matchId) {
        return latest(em.find(MatchCaseJpaEntity.class, matchId));
    }

    /** 조건 주체에 해당하는 인덱스를 사용하고, 상대가 여럿이어도 항상 같은 순서로 잠근다. */
    @Override
    public List<UUID> activeIds(UUID jobId, UUID instructorId) {
        String filter = jobId == null ? "m.instructorId = :id" : "m.jobRequestId = :id";
        return em.createQuery("""
                select m.id from MatchCaseJpaEntity m where m.state in (RESPONDING, INTERVIEWING)
                and m.hiringOutcome is null and
                """ + filter + " order by m.id", UUID.class)
                .setParameter("id", jobId == null ? instructorId : jobId).getResultList();
    }

    /** 조회와 저장이 같은 최신 회차를 사용한다. */
    private Optional<MatchCase.Current> latest(MatchCaseJpaEntity row) {
        if (row == null) return Optional.empty();
        var matchId = row.id;
        var latest = em.createQuery("""
                select r from MatchRoundJpaEntity r where r.caseId=:id order by r.roundNo desc
                """, MatchRoundJpaEntity.class).setParameter("id", matchId).setMaxResults(1).getSingleResultOrNull();
        return Optional.ofNullable(latest).map(round -> mapper.current(row, round));
    }

    /** 희망 대기 중인 사람과 거절한 쪽을 상대방의 진행 이력에 남기지 않는다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(MatchCase.Current current, MatchCase.Change change, Instant now) {
        var id = current.match().id();
        var row = em.find(MatchCaseJpaEntity.class, id);
        var round = em.find(MatchRoundJpaEntity.class, current.roundId());
        mapper.apply(row, round, change, now);
        switch (change.action()) {
            case WAITING -> event(id, round.id, "INTENT_RECORDED", "OPERATOR_ONLY", now);
            case MATCHED -> {
                schedule(id);
                event(id, round.id, "MATCHED", "PARTIES", now);
            }
            case DECLINED, EXPIRED -> event(id, round.id, "MATCH_ENDED", "PARTIES", change.at());
            case EXCLUDED, CANCELLED -> {
                if (change.action() == MatchCase.Action.CANCELLED) {
                    em.find(InterviewJpaEntity.class, id).state = "CANCELLED";
                }
                event(id, round.id, "EXCLUDED_AUTO_CLOSED", "OPERATOR_ONLY", now);
            }
            case REPLAY -> throw new IllegalStateException("이미 반영한 응답입니다.");
        }
    }

    /** 재추천이 성사되면 기존 면접의 일정 회차를 올려 지난 후보와 구분한다. */
    private void schedule(UUID caseId) {
        var interview = em.find(InterviewJpaEntity.class, caseId);
        if (interview == null) {
            interview = new InterviewJpaEntity();
            interview.caseId = caseId;
            interview.scheduleVersion = 1;
            interview.state = "SCHEDULING";
            em.persist(interview);
        } else {
            interview.scheduleVersion++;
            interview.venue = null;
            interview.selectedSlotId = null;
            interview.instructorConfirmedAt = null;
            interview.ownerConfirmedAt = null;
            interview.firstConfirmedAt = null;
            interview.clearAttendance();
            interview.state = "SCHEDULING";
        }
    }

    /** 신규 매칭 번호가 겹쳐도 트랜잭션을 실패시키지 않고 재시도할 수 있게 한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean save(Recommendation next, boolean first, UUID operator) {
        var match = next.match();
        if (first) {
            if (!insert(match, operator)) return false;
        } else {
            var previous = em.find(MatchCaseJpaEntity.class, match.id());
            // 재추천으로 공용 매칭 행이 다시 열리기 전에 해당 묶음의 종료 시각을 고정한다.
            em.createQuery("""
                    update MatchRoundJpaEntity r set r.archivedAt=:end
                    where r.caseId=:id and r.archivedAt is null
                    """).setParameter("end", previous.closedAt).setParameter("id", match.id()).executeUpdate();
            mapper.reopen(previous, next, operator);
        }
        em.persist(mapper.round(next));
        event(match.id(), next.round().id(), "RECOMMENDED", "PARTIES", next.round().window().sentAt());
        return true;
    }

    /** 공고·강사 고유 제약과 익명 번호 고유 제약을 모두 DB에서 확인한다. */
    private boolean insert(MatchCase match, UUID operator) {
        return em.createNativeQuery("""
                insert into match_case (id, job_request_id, owner_id, instructor_id, match_no,
                    source, created_by, state, created_at, updated_at)
                values (:id, :job, :owner, :teacher, :number, :source, :operator, 'RESPONDING', :now, :now)
                on conflict do nothing
                """).setParameter("id", match.id()).setParameter("job", match.jobId())
                .setParameter("owner", match.owner()).setParameter("teacher", match.instructor())
                .setParameter("source", operator == null ? "SERVER" : "OPERATOR").setParameter("operator", operator)
                .setParameter("number", match.number()).setParameter("now", match.createdAt()).executeUpdate() == 1;
    }

    /** {@inheritDoc} */
    @Override
    public List<Ongoing> exclusionTargets(UUID instructor) {
        return em.createQuery("""
                select m.id, m.jobRequestId from MatchCaseJpaEntity m
                where m.instructorId = :id and (m.state <> CLOSED
                    or (m.closeReason='HIRED' and exists (select c.id from DisclosureJpaEntity c
                        where c.caseId=m.id and c.endedAt is null))) order by m.id
                """, Ongoing.class).setParameter("id", instructor).getResultList();
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> instructorsForExclusion(List<UUID> jobs) {
        if (jobs.isEmpty()) return List.of();
        return em.createQuery("""
                select distinct m.instructorId from MatchCaseJpaEntity m where m.jobRequestId in :jobs
                and (m.state <> CLOSED or (m.closeReason='HIRED' and exists
                    (select c.id from DisclosureJpaEntity c where c.caseId=m.id and c.endedAt is null)))
                order by m.instructorId
                """, UUID.class).setParameter("jobs", jobs).getResultList();
    }

    /** 잠근 매칭만 종료한다. 취소 이력은 일정 저장과 함께 남긴다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void closeInterview(UUID caseId, Instant now) {
        mapper.closeInterview(em.find(MatchCaseJpaEntity.class, caseId), now);
    }

    /** 당사자에게 보이는 이력에는 회차 ID만 기록한다. */
    private void event(UUID id, UUID round, String type, String visibility, Instant now) {
        em.createNativeQuery("""
                insert into progress_event (id, case_id, event_type, visibility, occurred_at, details)
                values (:id, :caseId, :type, :visibility, :now, jsonb_build_object('roundId', cast(:round as uuid)))
                """).setParameter("id", UUID.randomUUID()).setParameter("caseId", id).setParameter("type", type)
                .setParameter("visibility", visibility).setParameter("now", now).setParameter("round", round).executeUpdate();
    }

    /** 활성 회차 부분 고유 인덱스가 있으므로 이전 종료를 먼저 DB에 반영한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replace(MatchCase.Reconfirmation replacement) {
        var next = replacement.next();
        var id = next.match().id();
        var at = next.round().window().sentAt();
        var old = em.find(MatchRoundJpaEntity.class, replacement.previous());
        old.outcome = "REPLACED";
        old.closedAt = at;
        em.find(MatchCaseJpaEntity.class, id).updatedAt = at;
        em.flush();
        var round = mapper.round(next);
        round.kind = "RECONFIRM";
        round.changedSide = replacement.side().name();
        if (replacement.retainWant()) {
            if (replacement.side() == MatchCase.Side.OWNER) {
                round.ownerIntent = old.ownerIntent;
                round.ownerIntentAt = old.ownerIntentAt;
            } else {
                round.instructorIntent = old.instructorIntent;
                round.instructorIntentAt = old.instructorIntentAt;
            }
        }
        em.persist(round);
        event(id, round.id, "RECONFIRM_REQUEST", "PARTIES", at);
    }

    /** 조건 종료는 거절이 아니므로 기존 희망과 미응답을 수정하지 않는다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void endRecommendation(MatchCase.Current current, boolean restricted, Instant now) {
        var id = current.match().id();
        var round = em.find(MatchRoundJpaEntity.class, current.roundId());
        round.closedAt = now;
        round.outcome = restricted ? "NOT_MATCHED" : "CONDITION_ENDED";
        var row = em.find(MatchCaseJpaEntity.class, id);
        row.state = MatchCase.State.CLOSED;
        row.closeReason = restricted ? "RESTRICTED" : "CONDITION_CHANGED";
        row.closedAt = now;
        row.updatedAt = now;
        event(id, round.id, restricted ? "MATCH_ENDED" : "CONDITION_ENDED", "PARTIES", now);
    }
}
