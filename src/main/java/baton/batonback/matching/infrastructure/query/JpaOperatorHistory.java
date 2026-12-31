package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.OperatorHistory;
import baton.batonback.matching.domain.matchcase.MatchPrivacy;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import baton.batonback.matching.infrastructure.ProgressPrivacy;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 공고·매칭 상세에서 이력 JSON 전체와 작성자, 수신자 식별자를 노출하지 않는다. */
@Repository
@RequiredArgsConstructor
class JpaOperatorHistory implements OperatorHistory {

    private final EntityManager em;
    private final Clock clock;

    /** 이력에 저장된 다른 처리 사유와 변경 전후 사본은 읽지 않는다. */
    @Override
    public List<Event> recent(Target target, int limit) {
        String scope = target.caseId() == null ? "job_request_id" : "case_id";
        List<?> events = em.createNativeQuery("""
                select e.event_type, e.occurred_at,
                       case when e.event_type in ('OPERATOR_NOTICE','INTERNAL_MEMO') and not %s
                            then e.details->>'message' end
                from progress_event e left join match_case m on m.id=e.case_id
                where e.%s=:id order by e.occurred_at desc, e.id desc
                """.formatted(ProgressPrivacy.EXPIRED, scope), Event.class)
                .setParameter("id", target.id()).setParameter("before", clock.instant().minus(MatchPrivacy.CONDITIONS))
                .setMaxResults(limit).getResultList();
        return events.stream().map(Event.class::cast).toList();
    }
}
