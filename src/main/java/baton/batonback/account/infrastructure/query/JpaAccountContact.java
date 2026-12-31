package baton.batonback.account.infrastructure.query;

import baton.batonback.account.api.AccountContact;
import baton.batonback.account.domain.account.NotificationSettings;
import baton.batonback.platform.NotificationMail;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 계정·인증 안내는 선택 알림 설정과 무관하게 받을 수 있다. */
@Repository
@RequiredArgsConstructor
class JpaAccountContact implements AccountContact {

    private final EntityManager em;
    private final NotificationMail mail;

    /** 서비스 알림함에만 전달하므로 이메일 설정과 인증 여부를 검사하지 않는다. */
    @Override
    public List<UUID> activeOperators() {
        return em.createQuery("""
                select a.id from AccountJpaEntity a where a.role = OPERATOR and a.status = ACTIVE
                """, UUID.class).getResultList();
    }

    /** 회원 모듈 안에서만 주소를 읽는다. 설정 확인 이후 계정이 바뀐 경우에는 전송하지 않는다. */
    @Override
    public Optional<Mailbox> mailbox(UUID id, Preference preference) {
        return eligible(id).filter(settings -> switch (preference) {
            case REQUIRED -> true;
            case RECOMMENDATION -> settings.receivesRecommendations();
            case INTERVIEW -> settings.receivesInterviewChanges();
        }).flatMap(settings -> Optional.ofNullable(em.createQuery("""
                select a.email from AccountJpaEntity a where a.id=:id and a.rowVersion=:version
                    and a.status=ACTIVE and a.emailVerifiedAt is not null
                """, String.class).setParameter("id", id).setParameter("version", settings.rowVersion())
                .getSingleResultOrNull()))
                .map(address -> (title, body) -> mail.send(address, title, body));
    }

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
