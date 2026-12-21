package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.application.port.ResponseDeadlines;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 열린 회차의 기한 인덱스를 이용하고 익명 조건 사본은 읽지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaResponseDeadlines implements ResponseDeadlines {

    private final EntityManager em;

    /** 추천 생성과는 독립된 작업 잠금을 사용하며 트랜잭션 종료 시 해제된다. */
    @Override
    public boolean tryStart() {
        return Boolean.TRUE.equals(em.createNativeQuery("""
                select pg_try_advisory_xact_lock(hashtext('baton.matching'), hashtext('response-deadlines'))
                """).getSingleResult());
    }

    /** 처리 도중 앞 페이지의 회차가 닫혀도 다음 페이지가 밀리지 않는다. */
    @Override
    public List<Target> due(Instant until, Target after, int limit) {
        String cursor = after == null ? "" : " and (r.expiresAt, r.id) > (:lastTime, :lastId)";
        var query = em.createQuery("""
                select r.caseId, r.id, r.sentAt, r.expiresAt
                from MatchRoundJpaEntity r join MatchCaseJpaEntity m on m.id = r.caseId
                where m.state = RESPONDING and r.closedAt is null and r.expiresAt <= :until
                    and (r.ownerIntent is null or r.instructorIntent is null)
                """ + cursor + " order by r.expiresAt, r.id", Target.class)
                .setParameter("until", until).setMaxResults(limit);
        if (after != null) {
            query.setParameter("lastTime", after.expiresAt()).setParameter("lastId", after.roundId());
        }
        return query.getResultList();
    }
}
