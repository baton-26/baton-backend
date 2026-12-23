package baton.batonback.safety.infrastructure.query;

import baton.batonback.account.api.SuspensionQuery;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 정지 이력이 사라졌거나 경고만 있는 비정상 상태에서는 임의로 계정을 열지 않는다. */
@Repository
@RequiredArgsConstructor
class JpaSuspensionQuery implements SuspensionQuery {

    private final EntityManager em;

    /** 만료 시각부터 해당 정지는 효력이 없다. 다른 장기·무기한 정지도 함께 확인한다. */
    @Override
    public boolean completed(UUID member, Instant now) {
        return Boolean.TRUE.equals(em.createNativeQuery("""
                select count(*) > 0 and bool_and(revoked_at is not null or (ends_at is not null and ends_at <= :now))
                from account_sanction where account_id=:member and kind='SUSPENSION' and starts_at <= :now
                """, Boolean.class).setParameter("member", member).setParameter("now", now).getSingleResult());
    }
}
