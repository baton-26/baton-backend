package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import baton.batonback.matching.domain.operation.OperatorRecommendation;
import baton.batonback.matching.domain.operation.OperatorRecommendation.Receipt;
import baton.batonback.matching.domain.operation.OperatorRecommendations;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 회원에게 보이는 추천 사건과 운영자에게만 보이는 전송 근거를 분리한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaOperatorRecommendations implements OperatorRecommendations {

    private final EntityManager em;

    /** 임시 번호가 만료되거나 매칭이 다시 열려도 과거 요청의 원래 회차를 찾는다. */
    @Override
    public Optional<Receipt> previous(UUID actor, OperatorRecommendation request) {
        em.createNativeQuery("select pg_advisory_xact_lock(hashtext('operator.recommend'), hashtext(:key))")
                .setParameter("key", actor + ":" + request.requestId()).getSingleResult();
        var row = (Object[]) em.createNativeQuery("""
                select m.job_request_id, e.details->>'candidateId', r.job_version, r.instructor_version,
                       m.id, m.match_no, r.id, r.round_no, r.expires_at
                from progress_event e join match_case m on m.id=e.case_id
                join match_round r on r.case_id=m.id and r.id=cast(e.details->>'roundId' as uuid)
                where e.actor_id=:actor and e.event_type='OPERATOR_RECOMMENDED' and e.details->>'requestId'=:key
                """).setParameter("actor", actor).setParameter("key", request.requestId().toString())
                .getSingleResultOrNull();
        if (row == null) return Optional.empty();
        if (!request.jobId().equals(row[0]) || !request.candidateId().toString().equals(row[1])) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        request.requireVersions((int) row[2], (int) row[3]);
        return Optional.of(new Receipt((UUID) row[4], (int) row[5], (UUID) row[6], (int) row[7], (Instant) row[8]));
    }

    /** 회원 번호나 조건 원문을 중복 저장하지 않고 기존 회차에 연결한다. */
    @Override
    public void record(UUID actor, OperatorRecommendation request, Recommendation next) {
        em.createNativeQuery("""
                insert into progress_event(id,case_id,actor_id,event_type,visibility,occurred_at,details)
                values (:id,:caseId,:actor,'OPERATOR_RECOMMENDED','OPERATOR_ONLY',:sentAt,
                    jsonb_build_object('roundId',cast(:round as uuid),'requestId',cast(:request as uuid),
                                       'candidateId',cast(:candidate as uuid)))
                """).setParameter("id", UUID.randomUUID()).setParameter("caseId", next.match().id())
                .setParameter("actor", actor).setParameter("sentAt", next.round().window().sentAt())
                .setParameter("round", next.round().id()).setParameter("request", request.requestId())
                .setParameter("candidate", request.candidateId()).executeUpdate();
    }
}
