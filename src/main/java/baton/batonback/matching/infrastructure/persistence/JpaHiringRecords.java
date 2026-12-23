package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.matching.domain.matchcase.HiringRecords;
import baton.batonback.matching.domain.matchcase.MatchCase;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 채용 결과는 매칭에, 사유를 포함한 경과는 운영자 전용 이력에 저장한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaHiringRecords implements HiringRecords {

    private final EntityManager em;
    private final MatchMapper mapper;
    private final JsonMapper json;

    /** 개인정보나 사유를 당사자 응답으로 역직렬화하지 않는다. */
    private record Reported(Hiring.Outcome previous, Hiring.Report report, Instant dueAt) {}

    /** 보고자가 같아도 모집 종료 선택이나 변경 사유가 다르면 다른 요청이다. */
    @Override
    public boolean repeated(UUID id, UUID actor, Hiring.Report input) {
        return em.createNativeQuery("""
                select 1 from progress_event where case_id=:id and actor_id=:actor
                    and event_type='HIRING_REPORTED' and details->'report'=cast(:input as jsonb) limit 1
                """).setParameter("id", id).setParameter("actor", actor)
                .setParameter("input", json.writeValueAsString(input)).getSingleResultOrNull() != null;
    }

    /** 공고 종료가 실패하면 이 변경도 함께 롤백된다. */
    @Override
    public UUID report(MatchCase.Current current, Hiring.Report input, Hiring next) {
        var id = current.match().id();
        mapper.writeHiring(em.find(MatchCaseJpaEntity.class, id), next, next.reportedAt());
        var details = new Reported(current.hiringOutcome(), input, next.dueAt());
        return event(id, next.reportedBy(), "HIRING_REPORTED", next.reportedAt(), details);
    }

    /** 매칭 잠금 뒤 이미 전송을 요청했는지 재검사한다. */
    @Override
    public boolean remind(UUID id, Instant now) {
        if (em.createNativeQuery("""
                select 1 from progress_event where case_id=:id and event_type='RESULT_RECORD_REQUEST' limit 1
                """).setParameter("id", id).getSingleResultOrNull() != null) return false;
        event(id, null, "RESULT_RECORD_REQUEST", now, java.util.Map.of());
        return true;
    }

    /** 업무 처리 사유는 운영 이력 외에 기록하지 않는다. */
    private UUID event(UUID id, UUID actor, String type, Instant at, Object details) {
        var event = UUID.randomUUID();
        em.createNativeQuery("""
                insert into progress_event (id,case_id,actor_id,event_type,visibility,occurred_at,details)
                values (:event,:id,:actor,:type,'OPERATOR_ONLY',:now,cast(:details as jsonb))
                """).setParameter("event", event).setParameter("id", id).setParameter("actor", actor)
                .setParameter("type", type).setParameter("now", at)
                .setParameter("details", json.writeValueAsString(details)).executeUpdate();
        return event;
    }

    /** 운영자 전용 이력에는 결론과 근거를 함께 저장한다. */
    private record Decision(Hiring.Outcome outcome, String grounds) {

        /** 근거 원문을 출력하지 않는다. */
        @Override
        public String toString() {
            return "Decision[" + outcome + "]";
        }
    }

    /** 실제 이의 접수와 구별되는 내부 이력만 남긴다. */
    @Override
    public UUID requireReview(UUID id, Hiring review, Instant now) {
        mapper.writeHiring(em.find(MatchCaseJpaEntity.class, id), review, now);
        return event(id, null, "HIRING_REVIEW_REQUIRED", now, java.util.Map.of());
    }

    /** 최초 보고자는 그대로 두고 사건별 실제 처리자와 시각은 별도 이력에 남긴다. */
    @Override
    public UUID decide(UUID id, UUID actor, Hiring.Event type, Hiring hiring, String grounds, Instant now) {
        mapper.writeHiring(em.find(MatchCaseJpaEntity.class, id), hiring, now);
        return event(id, actor, type.name(), now, new Decision(hiring.outcome(), grounds));
    }

    /** 최종 결론이 같아도 근거가 바뀌거나 다른 운영자가 제출하면 덮어쓰지 않는다. */
    @Override
    public boolean resolved(UUID id, UUID actor, Hiring.Resolution resolution) {
        return em.createNativeQuery("""
                select 1 from progress_event where case_id=:id and actor_id=:actor
                    and event_type='HIRING_DISPUTE_RESOLVED' and visibility='OPERATOR_ONLY'
                    and details=cast(:input as jsonb) limit 1
                """).setParameter("id", id).setParameter("actor", actor)
                .setParameter("input", json.writeValueAsString(resolution)).getSingleResultOrNull() != null;
    }
}
