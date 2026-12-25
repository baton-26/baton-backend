package baton.batonback.account.infrastructure.query;

import baton.batonback.account.api.AccountContact;
import baton.batonback.account.domain.account.NotificationSettings;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 계정·인증 안내는 선택 알림 설정과 무관하게 받을 수 있다. */
@Repository
@RequiredArgsConstructor
class JpaAccountContact implements AccountContact {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public boolean canReceiveRecommendation(UUID id) {
        return eligible(id).filter(NotificationSettings::receivesRecommendations).isPresent();
    }

    /** {@inheritDoc} */
    @Override
    public boolean canReceiveInterviewChange(UUID id) {
        return eligible(id).filter(NotificationSettings::receivesInterviewChanges).isPresent();
    }

    /** {@inheritDoc} */
    @Override
    public boolean canReceiveNotice(UUID id) {
        return eligible(id).isPresent();
    }

    /** 필수 안내도 활성 회원과 인증된 주소가 필요하다. 주소 원문은 조회하지 않는다. */
    private Optional<NotificationSettings> eligible(UUID id) {
        return Optional.ofNullable(em.createQuery("""
                select a.rowVersion, a.notifyEmail, a.notifyNewMatch, a.notifyInterviewChange
                from AccountJpaEntity a where a.id = :id and a.status = ACTIVE
                and a.email is not null and a.emailVerifiedAt is not null
                """, NotificationSettings.class).setParameter("id", id).getSingleResultOrNull());
    }
}
