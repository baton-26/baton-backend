package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.operation.OperatorNote;
import baton.batonback.matching.domain.operation.OperatorNote.Receipt;
import baton.batonback.matching.domain.operation.OperatorNotes;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 운영 기록의 요청 키와 수신자 사본은 외부 DTO에 전달하지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaOperatorNotes implements OperatorNotes {

    private final EntityManager em;
    private final JsonMapper json;

    /** 첫 INSERT 전에도 같은 운영자의 같은 요청만 직렬화한다. 다른 요청은 서로 기다리지 않는다. */
    @Override
    public Optional<Receipt> previous(UUID actor, OperatorNote note) {
        em.createNativeQuery("select pg_advisory_xact_lock(hashtext('operator.note'), hashtext(:key))")
                .setParameter("key", actor + ":" + note.requestId()).getSingleResult();
        var row = (Object[]) em.createNativeQuery("""
                select id, occurred_at, job_request_id, case_id, event_type, details->>'message'
                from progress_event where actor_id=:actor and details->>'requestId'=:key
                  and event_type in ('OPERATOR_NOTICE','INTERNAL_MEMO')
                """).setParameter("actor", actor).setParameter("key", note.requestId().toString())
                .getSingleResultOrNull();
        if (row == null) return Optional.empty();
        if (!Objects.equals(row[2], note.target().jobRequestId()) || !Objects.equals(row[3], note.target().caseId())
                || !note.kind().name().equals(row[4]) || !note.message().equals(row[5])) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return Optional.of(new Receipt((UUID) row[0], (Instant) row[1]));
    }

    /** 내부 메모는 회원 조회 대상에서 제외하고 수신자 목록도 비운다. */
    @Override
    public Receipt append(UUID actor, OperatorNote note, List<UUID> recipients, Instant now) {
        var id = UUID.randomUUID();
        var details = Map.of("requestId", note.requestId(), "message", note.message(), "recipients", recipients);
        em.createNativeQuery("""
                insert into progress_event(id, job_request_id, case_id, actor_id, event_type, visibility, occurred_at, details)
                values (:id, :job, :caseId, :actor, :kind, :visibility, :now, cast(:details as jsonb))
                """).setParameter("id", id).setParameter("job", note.target().jobRequestId())
                .setParameter("caseId", note.target().caseId()).setParameter("actor", actor)
                .setParameter("kind", note.kind().name())
                .setParameter("visibility", note.isNotice() ? "PARTIES" : "OPERATOR_ONLY")
                .setParameter("now", now).setParameter("details", json.writeValueAsString(details)).executeUpdate();
        return new Receipt(id, now);
    }
}
