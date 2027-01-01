package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.api.DisclosureAccounts;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.AccountStatus;
import baton.batonback.account.domain.account.InstructorContact;
import baton.batonback.account.domain.account.InstructorContacts;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 계정 엔티티의 낙관적 잠금과 정보 공개용 버전을 별도로 적용한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaInstructorContacts implements InstructorContacts, DisclosureAccounts {

    private final EntityManager em;

    /** 본인 수정 화면에서 조회할 수 있는 활성 강사인지 확인한다. */
    private AccountJpaEntity instructor(UUID account) {
        var row = em.find(AccountJpaEntity.class, account);
        if (row == null || row.getStatus() != AccountStatus.ACTIVE || row.getRole() != AccountRole.INSTRUCTOR) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return row;
    }

    /** {@inheritDoc} */
    @Override
    public InstructorContact get(UUID account) {
        var row = instructor(account);
        return new InstructorContact(row.getName(), row.getPhone(), row.getInfoVersion());
    }

    /** {@inheritDoc} */
    @Override
    public void update(UUID account, InstructorContact contact, Instant now) {
        instructor(account).updateContact(contact, now);
        em.flush();
    }

    /** 양쪽의 정보 변경과 동의가 엇갈리지 않게 한다. 상대방의 원문은 읽지 않는다. */
    @Override
    public Versions lockVersions(UUID owner, UUID instructor) {
        var versions = em.createQuery("""
                select a.id, a.infoVersion,
                       (length(trim(coalesce(a.name, ''))) > 0 and length(trim(coalesce(a.phone, ''))) > 0)
                from AccountJpaEntity a
                where a.id in :ids and a.status = ACTIVE order by a.id
                """, Object[].class).setParameter("ids", List.of(owner, instructor))
                .setLockMode(LockModeType.PESSIMISTIC_READ).getResultList();
        if (versions.size() != 2) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        boolean ownerFirst = owner.equals(versions.getFirst()[0]);
        var school = ownerFirst ? versions.getFirst() : versions.getLast();
        var teacher = ownerFirst ? versions.getLast() : versions.getFirst();
        return new Versions((int) school[1], (int) teacher[1], (boolean) teacher[2]);
    }

    /** {@inheritDoc} */
    @Override
    public Personal own(CurrentUser user) {
        var contact = get(user.require("INSTRUCTOR"));
        return new Personal(contact.name(), contact.phone());
    }

    /** 승인 당시 버전의 활성 강사 정보만 읽는다. */
    @Override
    public Personal disclosed(UUID instructor, int expectedVersion) {
        var contact = em.createQuery("""
                select a.name, a.phone from AccountJpaEntity a
                where a.id=:id and a.role=INSTRUCTOR and a.status=ACTIVE and a.infoVersion=:version
                """, Personal.class).setParameter("id", instructor).setParameter("version", expectedVersion)
                .getSingleResultOrNull();
        if (contact == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        return contact;
    }
}
