package baton.batonback.academy.infrastructure.query;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.account.api.RecommendationAccounts;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 원장의 학원만 찾고 학원명·연락처·검수 정보는 모듈 안에 둔다. */
@Repository
@RequiredArgsConstructor
class JpaOwnedAcademies implements OwnedAcademies {

    private final EntityManager em;
    private final RecommendationAccounts accounts;

    /** 학원 소유권 검사와 별도로 로그인 이후 발생한 이용 제한을 확인한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRecruiter(UUID owner) {
        if (!accounts.lockActiveOwner(owner)) throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> idsOf(UUID ownerId) {
        return em.createQuery("select a.id from AcademyJpaEntity a where a.ownerId = :owner", UUID.class)
                .setParameter("owner", ownerId).getResultList();
    }

    /** {@inheritDoc} */
    @Override
    public UUID ownerOf(UUID academyId) {
        return em.createQuery("select a.ownerId from AcademyJpaEntity a where a.id = :id", UUID.class)
                .setParameter("id", academyId).getSingleResult();
    }

    /** 소유권과 승인을 다시 검사하고 학원의 다른 식별 정보는 반환하지 않는다. */
    @Override
    public String interviewAddress(UUID ownerId, UUID academyId) {
        return em.createQuery("""
                select a.address from AcademyJpaEntity a
                where a.id = :id and a.ownerId = :owner and a.verificationStatus = :approved
                """, String.class).setParameter("id", academyId).setParameter("owner", ownerId)
                .setParameter("approved", ReviewStatus.APPROVED).getSingleResultOrNull();
    }

    /** 학원 삭제의 쓰기 잠금과 짝을 이룬다. 여러 초안을 동시에 생성할 수 있다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public WriteRules forWrite(UUID ownerId, UUID academyId) {
        var academy = em.createQuery("""
                select a.name, a.verificationStatus from AcademyJpaEntity a where a.id = :id and a.ownerId = :owner
                """, Object[].class).setParameter("id", academyId).setParameter("owner", ownerId)
                .setLockMode(LockModeType.PESSIMISTIC_READ).getSingleResultOrNull();
        if (academy == null) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        String name = normalized((String) academy[0]);
        return new WriteRules(academy[1] == ReviewStatus.APPROVED,
                text -> !name.isBlank() && normalized(text).contains(name));
    }

    /** 학원명 전체를 비교한다. 학원·교습소를 떼면 수학 같은 일반 과목명도 걸릴 수 있다. */
    private static String normalized(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
