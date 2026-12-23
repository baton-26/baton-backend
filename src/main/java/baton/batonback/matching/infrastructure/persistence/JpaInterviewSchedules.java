package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.application.command.InterviewConditionHistory;
import baton.batonback.matching.application.query.ConditionNotice;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Slot;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 매칭의 현재 일정만 변경한다. 지난 후보를 갱신하거나 삭제하지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaInterviewSchedules implements InterviewSchedules, InterviewConditionHistory {

    private final EntityManager em;
    private final JsonMapper json;

    /** 매칭을 잠근 뒤 그 시점의 면접과 후보를 읽는다. */
    @Override
    public Optional<InterviewSchedule> current(UUID caseId) {
        return read(em.find(InterviewJpaEntity.class, caseId));
    }

    /** 조건 변경으로 취소 여부를 결정하기 전에 일정 행을 잠근다. */
    @Override
    public Optional<InterviewSchedule> lock(UUID caseId) {
        return read(em.find(InterviewJpaEntity.class, caseId, LockModeType.PESSIMISTIC_WRITE));
    }

    /** 조회와 저장에 같은 일정 회차와 후보만 제공한다. */
    private Optional<InterviewSchedule> read(InterviewJpaEntity row) {
        if (row == null) return Optional.empty();
        var caseId = row.caseId;
        var slots = em.createQuery("""
                select s from InterviewSlotJpaEntity s
                where s.caseId = :id and s.scheduleVersion = :version
                """, InterviewSlotJpaEntity.class).setParameter("id", caseId)
                .setParameter("version", row.scheduleVersion).getResultList().stream()
                .map(s -> new Slot(s.id, new Time(s.startAt, s.endAt))).toList();
        return Optional.of(new InterviewSchedule(row.state, row.scheduleVersion, row.venue, slots,
                row.selectedSlotId, row.instructorConfirmedAt, row.ownerConfirmedAt, row.firstConfirmedAt, row.heldStatus));
    }

    /** 일정 회차와 장소를 반영하고 새로 제시한 후보만 추가한다. */
    @Override
    public void save(MatchCase match, InterviewSchedule schedule, Instant now) {
        var row = em.find(InterviewJpaEntity.class, match.id());
        write(row, schedule);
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

    /** 새 후보 제시와 일정 변경에 같은 매핑을 사용해 지난 회차의 선택이 남지 않게 한다. */
    private void write(InterviewJpaEntity row, InterviewSchedule schedule) {
        row.state = schedule.state();
        row.scheduleVersion = schedule.version();
        row.venue = schedule.venue();
        row.selectedSlotId = schedule.selectedSlotId();
        row.instructorConfirmedAt = schedule.instructorConfirmedAt();
        row.ownerConfirmedAt = schedule.ownerConfirmedAt();
        row.firstConfirmedAt = schedule.firstConfirmedAt();
    }

    /** 과거 회차의 후보를 수정하지 않고 변경 결과의 회차와 선택만 이력에 남긴다. */
    @Override
    public UUID update(UUID caseId, InterviewSchedule schedule, UUID actor, InterviewSchedule.Event event, Instant now) {
        write(em.find(InterviewJpaEntity.class, caseId), schedule);
        var id = UUID.randomUUID();
        em.createNativeQuery("""
                insert into progress_event (id, case_id, actor_id, event_type, visibility, occurred_at, details)
                values (:id, :caseId, :actor, :event, 'PARTIES', :now,
                    jsonb_strip_nulls(jsonb_build_object('scheduleVersion', cast(:version as integer),
                                                        'slotId', cast(:slot as uuid))))
                """).setParameter("id", id).setParameter("caseId", caseId).setParameter("actor", actor)
                .setParameter("event", event.name()).setParameter("now", now)
                .setParameter("version", schedule.version()).setParameter("slot", schedule.selectedSlotId())
                .executeUpdate();
        return id;
    }

    /** 요청 직후의 같은 회차·처리자·행동인 경우만 재전송으로 판단한다. */
    @Override
    public boolean recorded(UUID caseId, int version, UUID actor, InterviewSchedule.Event event) {
        return em.createNativeQuery("""
                select 1 from progress_event where case_id = :caseId and actor_id = :actor and event_type = :event
                    and details->>'scheduleVersion' = :version limit 1
                """).setParameter("caseId", caseId).setParameter("actor", actor)
                .setParameter("event", event.name()).setParameter("version", Integer.toString(version))
                .getSingleResultOrNull() != null;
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

    /** 재조율 직후에는 원래 회차와 선택이 이력에만 남아 있다. */
    @Override
    public boolean alreadyRecorded(UUID id, UUID actor, Attendance attendance) {
        return em.createNativeQuery("""
                select 1 from progress_event where case_id=:id and actor_id=:actor
                and event_type='INTERVIEW_ATTENDANCE' and details=cast(:details as jsonb)
                """).setParameter("id", id).setParameter("actor", actor)
                .setParameter("details", json.writeValueAsString(attendance)).getSingleResultOrNull() != null;
    }

    /** 면접은 닫아도 진행한 경우에는 채용 결과를 입력할 수 있게 매칭을 열어 둔다. */
    @Override
    public UUID record(UUID id, UUID actor, Attendance attendance, InterviewSchedule next, Instant now) {
        var row = em.find(InterviewJpaEntity.class, id);
        write(row, next);
        if (attendance.rescheduling()) {
            row.clearAttendance();
        } else {
            row.heldStatus = next.heldStatus();
            row.notHeldReason = attendance.reason();
            row.heldRecordedBy = actor;
            row.heldRecordedAt = now;
        }
        var match = em.find(MatchCaseJpaEntity.class, id);
        match.updatedAt = now;
        if (attendance.next() == Attendance.Next.CLOSE) {
            match.state = MatchCase.State.CLOSED;
            match.closeReason = "INTERVIEW_NOT_HELD";
            match.closedAt = now;
        }
        var event = UUID.randomUUID();
        em.createNativeQuery("""
                insert into progress_event (id,case_id,actor_id,event_type,visibility,occurred_at,details)
                values (:event,:id,:actor,'INTERVIEW_ATTENDANCE','OPERATOR_ONLY',:now,cast(:details as jsonb))
                """).setParameter("event", event).setParameter("id", id).setParameter("actor", actor)
                .setParameter("now", now).setParameter("details", json.writeValueAsString(attendance)).executeUpdate();
        return event;
    }

    /** 성사된 추천은 보존하고 취소한 경우에만 면접과 매칭을 닫는다. */
    @Override
    public UUID record(UUID id, UUID round, UUID actor, InterviewSchedule schedule,
            ConditionNotice notice, Instant now) {
        boolean cancelled = "CANCELLED".equals(schedule.state());
        if (cancelled) {
            em.find(InterviewJpaEntity.class, id).state = "CANCELLED";
            var match = em.find(MatchCaseJpaEntity.class, id);
            match.state = MatchCase.State.CLOSED;
            match.closeReason = "CONDITION_CHANGED";
            match.closedAt = now;
            match.updatedAt = now;
        }
        var event = UUID.randomUUID();
        em.createNativeQuery("""
                insert into progress_event (id, case_id, actor_id, event_type, visibility, occurred_at, details)
                values (:event, :id, :actor, :type, 'PARTIES', :now,
                    jsonb_build_object('roundId', cast(:round as uuid), 'scheduleVersion', :version,
                        'change', cast(:change as jsonb)))
                """).setParameter("event", event).setParameter("id", id).setParameter("actor", actor)
                .setParameter("type", cancelled ? "INTERVIEW_CONDITION_CANCELLED" : "CONDITION_CHANGE_NOTICE")
                .setParameter("now", now).setParameter("round", round).setParameter("version", schedule.version())
                .setParameter("change", json.writeValueAsString(notice)).executeUpdate();
        return event;
    }
}
