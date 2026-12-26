package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.account.AccountStatus;
import baton.batonback.account.domain.account.NotificationSettings;
import baton.batonback.account.domain.account.NotificationSettingsRepository;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 조회는 네 칸만 선택하고, 변경은 기존 회원 엔티티의 버전 검사에 참여한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaNotificationSettings implements NotificationSettingsRepository {

    private final EntityManager em;

    /** 인증 이후 이용 상태가 바뀐 계정의 설정은 반환하지 않는다. */
    @Override
    public NotificationSettings get(UUID member) {
        var result = em.createQuery("""
                select a.rowVersion, a.notifyEmail, a.notifyNewMatch, a.notifyInterviewChange
                from AccountJpaEntity a where a.id = :member and a.status = ACTIVE
                """, NotificationSettings.class).setParameter("member", member).getSingleResultOrNull();
        if (result == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        return result;
    }

    /** 변경 전 회원 엔티티를 읽어 저장 시점까지 같은 낙관적 잠금 버전을 사용한다. */
    @Override
    public NotificationSettings forChange(UUID member) {
        return active(member).notificationSettings();
    }

    /** 변경한 행의 실제 버전을 응답에 담기 위해 저장 직후 동기화한다. */
    @Override
    public NotificationSettings save(UUID member, NotificationSettings requested, Instant at) {
        var row = active(member);
        row.updateNotificationSettings(requested, at);
        em.flush();
        return row.notificationSettings();
    }

    /** 동일한 트랜잭션에서는 최초에 읽어 둔 관리 객체를 재사용한다. */
    private AccountJpaEntity active(UUID member) {
        var row = em.find(AccountJpaEntity.class, member);
        if (row == null || row.getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return row;
    }
}
