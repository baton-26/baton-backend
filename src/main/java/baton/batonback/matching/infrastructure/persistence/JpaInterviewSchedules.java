package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Slot;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 매칭의 현재 일정만 변경한다. 지난 후보를 갱신하거나 삭제하지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaInterviewSchedules implements InterviewSchedules {

    private final EntityManager em;

    /** 매칭을 잠근 뒤 그 시점의 면접과 후보를 읽는다. */
    @Override
    public Optional<InterviewSchedule> current(UUID caseId) {
        var row = em.find(InterviewJpaEntity.class, caseId);
        if (row == null) return Optional.empty();
        var slots = em.createQuery("""
                select s from InterviewSlotJpaEntity s
                where s.caseId = :id and s.scheduleVersion = :version
                """, InterviewSlotJpaEntity.class).setParameter("id", caseId)
                .setParameter("version", row.scheduleVersion).getResultList().stream()
                .map(s -> new Slot(s.id, new Time(s.startAt, s.endAt))).toList();
        return Optional.of(new InterviewSchedule(row.state, row.scheduleVersion, row.venue, slots));
    }

    /** 일정 회차와 장소를 반영하고 새로 제시한 후보만 추가한다. */
    @Override
    public void save(MatchCase match, InterviewSchedule schedule, Instant now) {
        var row = em.find(InterviewJpaEntity.class, match.id());
        row.scheduleVersion = schedule.version();
        row.venue = schedule.venue();
        for (var slot : schedule.slots()) {
            var candidate = new InterviewSlotJpaEntity();
            candidate.id = slot.id();
            candidate.caseId = match.id();
            candidate.scheduleVersion = schedule.version();
            candidate.startAt = slot.time().startAt();
            candidate.endAt = slot.time().endAt();
            candidate.proposedBy = match.owner();
            candidate.createdAt = now;
            em.persist(candidate);
        }
        // 공개할 진행 이력에는 면접 장소와 원장 연락처를 넣지 않는다.
        em.createNativeQuery("""
                insert into progress_event (id, case_id, actor_id, event_type, visibility, occurred_at, details)
                values (:id, :caseId, :actor, 'SLOTS_PROPOSED', 'PARTIES', :now,
                        jsonb_build_object('scheduleVersion', cast(:version as integer)))
                """).setParameter("id", UUID.randomUUID()).setParameter("caseId", match.id())
                .setParameter("actor", match.owner()).setParameter("now", now)
                .setParameter("version", schedule.version()).executeUpdate();
    }

    /** 같은 회차를 다시 점검해도 최초의 만료 이력과 알림만 남긴다. */
    @Override
    public boolean recordExpiry(UUID caseId, int version, Instant now) {
        return em.createNativeQuery("""
                insert into progress_event (id, case_id, event_type, visibility, occurred_at, details)
                values (:id, :caseId, 'SLOTS_EXPIRED', 'PARTIES', :now,
                        jsonb_build_object('scheduleVersion', cast(:version as integer)))
                on conflict do nothing
                """).setParameter("id", UUID.randomUUID()).setParameter("caseId", caseId)
                .setParameter("version", version).setParameter("now", now).executeUpdate() == 1;
    }
}
