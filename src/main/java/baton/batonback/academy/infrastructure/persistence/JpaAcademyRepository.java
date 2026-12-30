package baton.batonback.academy.infrastructure.persistence;

import baton.batonback.academy.domain.Academy;
import baton.batonback.academy.domain.AcademyRepository;
import baton.batonback.academy.domain.Verification;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 학원 행을 먼저 갱신해 동시 검수와 재신청의 충돌을 DB에서 확인한다. */
@Repository
@RequiredArgsConstructor
class JpaAcademyRepository implements AcademyRepository {

    private final EntityManager em;
    private final AcademyMapper mapper;

    /** {@inheritDoc} */
    @Override
    public Academy get(UUID id) {
        var row = em.find(AcademyJpaEntity.class, id);
        if (row == null) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return mapper.read(row);
    }

    /** 삭제 검사와 실제 삭제 사이에 같은 학원의 새 공고가 들어오지 못하게 한다. */
    @Override
    public Academy forDeletion(UUID id, UUID ownerId) {
        var row = em.createQuery("""
                select a from AcademyJpaEntity a where a.id = :id and a.ownerId = :owner
                """, AcademyJpaEntity.class).setParameter("id", id).setParameter("owner", ownerId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull();
        if (row == null) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return mapper.read(row);
    }

    /** {@inheritDoc} */
    @Override
    public void add(Academy academy, Instant now) {
        var row = new AcademyJpaEntity();
        mapper.write(row, academy, now);
        em.persist(row);
    }

    /** {@inheritDoc} */
    @Override
    public Academy update(Academy academy, Instant now) {
        var row = em.find(AcademyJpaEntity.class, academy.id());
        mapper.write(row, academy, now);
        em.flush();
        return mapper.read(row);
    }

    /** {@inheritDoc} */
    @Override
    public void delete(UUID id) {
        em.remove(em.find(AcademyJpaEntity.class, id));
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Verification> latest(UUID academyId) {
        var row = em.createQuery("""
                select v from VerificationJpaEntity v where v.academyId = :id and v.erasedAt is null
                order by v.submittedAt desc, v.id desc
                """, VerificationJpaEntity.class).setParameter("id", academyId).setMaxResults(1)
                .getSingleResultOrNull();
        return Optional.ofNullable(row).map(mapper::read);
    }

    /** {@inheritDoc} */
    @Override
    public void submit(Verification review) {
        em.persist(mapper.submission(review));
    }

    /** {@inheritDoc} */
    @Override
    public Verification review(UUID id) {
        var row = em.find(VerificationJpaEntity.class, id);
        if (row == null || row.erasedAt != null || !"ACADEMY".equals(row.kind)) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return mapper.read(row);
    }

    /** {@inheritDoc} */
    @Override
    public void decide(Verification review) {
        mapper.recordDecision(em.find(VerificationJpaEntity.class, review.id()), review);
        em.flush();
    }
}
