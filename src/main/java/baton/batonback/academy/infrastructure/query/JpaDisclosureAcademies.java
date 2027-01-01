package baton.batonback.academy.infrastructure.query;

import baton.batonback.academy.api.DisclosureAcademies;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 담당자 연락처 수정·재검수와 면접 공개 동의 사이에서 학원 정보를 고정한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaDisclosureAcademies implements DisclosureAcademies {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public Version lockVersion(UUID owner, UUID academy) {
        var version = em.createQuery("""
                select a.infoVersion,
                       (length(trim(coalesce(a.name, ''))) > 0 and length(trim(coalesce(a.contact, ''))) > 0),
                       length(trim(coalesce(a.address, ''))) > 0
                from AcademyJpaEntity a
                where a.id=:id and a.ownerId=:owner and a.verificationStatus=APPROVED
                """, Version.class).setParameter("id", academy).setParameter("owner", owner)
                .setLockMode(LockModeType.PESSIMISTIC_READ).getSingleResultOrNull();
        if (version == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        return version;
    }

    /** {@inheritDoc} */
    @Override
    public Details own(CurrentUser user, UUID academy) {
        var details = em.createQuery("""
                select a.name, a.contact, a.address from AcademyJpaEntity a
                where a.id=:id and a.ownerId=:owner and a.verificationStatus=APPROVED
                """, Details.class).setParameter("id", academy)
                .setParameter("owner", user.require("OWNER")).getSingleResultOrNull();
        if (details == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        return details;
    }

    /** 원장 개인 번호를 포함하지 않고 승인 학원과 정보 버전을 다시 대조한다. */
    @Override
    public Details disclosed(UUID owner, UUID academy, int expectedVersion) {
        var details = em.createQuery("""
                select a.name, a.contact, a.address from AcademyJpaEntity a
                where a.id=:id and a.ownerId=:owner and a.verificationStatus=APPROVED and a.infoVersion=:version
                """, Details.class).setParameter("id", academy).setParameter("owner", owner)
                .setParameter("version", expectedVersion).getSingleResultOrNull();
        if (details == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        return details;
    }
}
