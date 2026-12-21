package baton.batonback.safety.infrastructure.query;

import baton.batonback.safety.api.ConnectionRestrictions;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 후보 묶음마다 양방향 차단과 정지 기록을 조회한다. */
@Repository
@RequiredArgsConstructor
class JpaConnectionRestrictions implements ConnectionRestrictions {

    private final EntityManager em;

    /** 경고와 조기 해제된 정지를 제외하고 종료 시각부터 즉시 허용한다. */
    @Override
    public Set<UUID> suspended(Collection<UUID> accounts, Instant now) {
        if (accounts.isEmpty()) return Set.of();
        var query = em.createNativeQuery("""
                select distinct account_id from account_sanction
                where account_id in (:ids) and kind = 'SUSPENSION' and revoked_at is null
                    and starts_at <= :now and (ends_at is null or ends_at > :now)
                """, UUID.class).setParameter("ids", accounts).setParameter("now", now);
        return ids(query.getResultList());
    }

    /** 양쪽 중 누가 먼저 차단했는지와 관계없이 상대 번호만 반환한다. */
    @Override
    public Set<UUID> blocked(UUID account, Collection<UUID> others, Instant now) {
        if (others.isEmpty()) return Set.of();
        var query = em.createNativeQuery("""
                select case when blocker_id = :me then blocked_id else blocker_id end
                from account_block where ended_at is null and started_at <= :now
                  and ((blocker_id = :me and blocked_id in (:ids))
                    or (blocked_id = :me and blocker_id in (:ids)))
                """, UUID.class).setParameter("me", account).setParameter("ids", others).setParameter("now", now);
        return ids(query.getResultList());
    }

    /** 양쪽 모두 차단한 경우에도 같은 상대를 한 번만 센다. */
    private Set<UUID> ids(Collection<?> rows) {
        return rows.stream().map(UUID.class::cast).collect(Collectors.toUnmodifiableSet());
    }
}
