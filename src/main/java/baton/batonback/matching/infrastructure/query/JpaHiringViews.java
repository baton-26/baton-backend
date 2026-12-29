package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.HiringViews;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 진행 기록이 있는 당사자의 매칭만 대상으로 한다. */
@Repository
@RequiredArgsConstructor
class JpaHiringViews implements HiringViews {

    private final EntityManager em;

    /** 종료된 매칭에서도 결과만 읽으며, 성사 전에 끝난 추천이나 미진행 건은 제외한다. */
    @Override
    public List<Row> results(Viewer viewer, UUID id, UUID after, int limit) {
        String member = viewer.owner() ? "m.ownerId" : "m.instructorId";
        String filter = id == null ? "" : " and m.id=:id";
        String cursor = after == null ? "" : " and m.id > :after";
        var query = em.createQuery("""
                select m.id, r.id, m.jobRequestId, m.matchNo, m.hiringOutcome, m.hiringConfirmDueAt, m.hiringConfirmedAt,
                       m.hiringDisputedAt
                from MatchCaseJpaEntity m join InterviewJpaEntity i on i.caseId=m.id
                    join MatchRoundJpaEntity r on r.caseId=m.id
                where %s=:viewer and i.state='CLOSED' and i.heldStatus=HELD
                    and r.outcome='MATCHED'
                    and r.roundNo=(select max(lastRound.roundNo) from MatchRoundJpaEntity lastRound where lastRound.caseId=m.id)
                    and (m.state=INTERVIEWING or m.closeReason in ('HIRED','NOT_HIRED'))
                """.formatted(member) + filter + cursor + " order by m.id", Row.class)
                .setParameter("viewer", viewer.id()).setMaxResults(limit);
        if (id != null) query.setParameter("id", id);
        if (after != null) query.setParameter("after", after);
        return query.getResultList();
    }

    /** 조회는 사건을 배정하거나 처리하지 않는다. 처리로 줄어든 목록에서도 ID 순서를 유지한다. */
    @Override
    public List<Dispute> pending(UUID after, int limit) {
        String cursor = after == null ? "" : " and m.id > :after";
        var query = em.createQuery("""
                select m.id, m.matchNo, m.resultReportedAt, m.hiringDisputedAt from MatchCaseJpaEntity m
                where m.state=INTERVIEWING and m.hiringOutcome='UNDER_REVIEW'
                    and m.hiringDisputeReviewedAt is null
                    and m.hiringConfirmedAt is null
                """ + cursor + " order by m.id", Dispute.class).setMaxResults(limit);
        if (after != null) query.setParameter("after", after);
        return query.getResultList();
    }
}
