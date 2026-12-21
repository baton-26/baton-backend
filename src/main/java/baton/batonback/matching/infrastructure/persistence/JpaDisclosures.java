package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.Disclosure.Consent;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import baton.batonback.matching.domain.matchcase.Disclosures;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 매칭 모듈의 테이블만 사용한다. 학원에 속한 공고 번호는 구인 모듈에서 받는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaDisclosures implements Disclosures {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public List<Consent> active(UUID id) {
        return em.createQuery("""
                select c from DisclosureJpaEntity c where c.caseId=:id and c.endedAt is null order by c.side
                """, DisclosureJpaEntity.class).setParameter("id", id).getResultList().stream()
                .map(DisclosureJpaEntity::read).toList();
    }

    /** {@inheritDoc} */
    @Override
    public long revision(UUID id, Side side) {
        return em.createQuery("""
                select count(c) from DisclosureJpaEntity c where c.caseId=:id and c.side=:side and c.endedAt is not null
                """, Long.class).setParameter("id", id).setParameter("side", side).getSingleResult();
    }

    /** {@inheritDoc} */
    @Override
    public long venueVersion(UUID id) {
        return ((Number) em.createNativeQuery("""
                select count(*) from progress_event where case_id=:id and event_type='INTERVIEW_PLACE_CHANGED'
                """).setParameter("id", id).getSingleResult()).longValue();
    }

    /** {@inheritDoc} */
    @Override
    public void add(Consent consent) {
        em.persist(new DisclosureJpaEntity(consent));
    }

    /** {@inheritDoc} */
    @Override
    public void end(UUID consentId, End reason, Instant now) {
        var row = em.find(DisclosureJpaEntity.class, consentId);
        row.endReason = reason.name();
        row.endedAt = now;
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> casesForInstructor(UUID instructor) {
        return em.createQuery("""
                select c.caseId from DisclosureJpaEntity c join MatchCaseJpaEntity m on m.id=c.caseId
                where m.instructorId=:id and c.side=INSTRUCTOR and c.endedAt is null order by c.caseId
                """, UUID.class).setParameter("id", instructor).getResultList();
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> casesForJobs(List<UUID> jobs) {
        if (jobs.isEmpty()) return List.of();
        return em.createQuery("""
                select distinct c.caseId from DisclosureJpaEntity c join MatchCaseJpaEntity m on m.id=c.caseId
                where m.jobRequestId in :jobs and c.endedAt is null order by c.caseId
                """, UUID.class).setParameter("jobs", jobs).getResultList();
    }
}
