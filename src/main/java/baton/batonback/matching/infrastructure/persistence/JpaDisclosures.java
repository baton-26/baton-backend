package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.Disclosure;
import baton.batonback.matching.domain.matchcase.Disclosure.Consent;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import baton.batonback.matching.domain.matchcase.Disclosures;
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

/** 매칭 모듈의 테이블만 사용한다. 학원에 속한 공고 번호는 구인 모듈에서 받는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaDisclosures implements Disclosures {

    private final EntityManager em;

    /** 같은 면접·회차의 후보를 양측이 확정했을 때만 후보 번호가 채워진다. */
    @Override
    public Optional<Disclosure.Schedule> schedule(UUID id) {
        return Optional.ofNullable(em.createQuery("""
                select i.state, i.scheduleVersion, s.id, i.heldStatus, length(trim(coalesce(i.venue, ''))) > 0
                from InterviewJpaEntity i left join InterviewSlotJpaEntity s
                  on s.id=i.selectedSlotId and s.caseId=i.caseId and s.scheduleVersion=i.scheduleVersion
                  and i.ownerConfirmedAt is not null and i.instructorConfirmedAt is not null
                where i.caseId=:id
                """, Disclosure.Schedule.class).setParameter("id", id).getSingleResultOrNull());
    }

    /** 매칭 잠금이 유지되므로 상태와 같은 시점의 장소를 읽는다. */
    @Override
    public String venue(UUID id) {
        return em.createQuery("select i.venue from InterviewJpaEntity i where i.caseId=:id", String.class)
                .setParameter("id", id).getSingleResult();
    }

    /** 원장 편집용 누적 횟수와 달리 공개 화면에서는 확정된 후보에 속하는 변경만 센다. */
    @Override
    public VenueHistory venueHistory(UUID id, UUID slotId) {
        var row = (Object[]) em.createNativeQuery("""
                select max(cast(id as text)) filter (where event_type='INTERVIEW_CONFIRMED'),
                       count(*) filter (where event_type='INTERVIEW_PLACE_CHANGED')
                from progress_event where case_id=:id and details->>'slotId'=:slot
                  and event_type in ('INTERVIEW_CONFIRMED','INTERVIEW_PLACE_CHANGED')
                """).setParameter("id", id).setParameter("slot", slotId.toString()).getSingleResult();
        return new VenueHistory((String) row[0], ((Number) row[1]).longValue());
    }

    /** 매칭 잠금 이후 양쪽 동의를 같은 순서로 읽는다. */
    @Override
    public List<Consent> active(UUID id) {
        return read(id, LockModeType.NONE);
    }

    /** 종료 처리 중에는 동의가 도중에 바뀌지 않도록 한다. */
    @Override
    public List<Consent> lockActive(UUID id) {
        return read(id, LockModeType.PESSIMISTIC_WRITE);
    }

    /** 조회와 종료에 같은 활성 조건을 적용한다. */
    private List<Consent> read(UUID id, LockModeType lock) {
        return em.createQuery("""
                select c from DisclosureJpaEntity c where c.caseId=:id and c.endedAt is null order by c.side
                """, DisclosureJpaEntity.class).setParameter("id", id).setLockMode(lock).getResultList().stream()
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
