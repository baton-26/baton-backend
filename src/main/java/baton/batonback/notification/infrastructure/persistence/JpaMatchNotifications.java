package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.account.api.AccountContact;
import baton.batonback.notification.api.MatchNotifications;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 추천 알림에는 회원과 매칭 참조만 남기고 메일 주소와 조건은 복사하지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaMatchNotifications implements MatchNotifications {

    private final EntityManager em;
    private final AccountContact contacts;

    /** 서비스 안 알림은 항상 만들고 채널별 전달 여부만 분리한다. */
    @Override
    public void recommended(UUID match, UUID round, UUID owner, UUID instructor, Instant now, Instant emailAt) {
        for (UUID member : List.of(owner, instructor)) {
            var notice = insert(member, match, "NEW_MATCH", round, now);
            if (notice == null) continue;
            boolean send = emailAt != null && contacts.canReceiveRecommendation(member);
            em.createNativeQuery("""
                    insert into notification_delivery
                        (id, notification_id, channel, delivery_state, next_attempt_at, created_at, updated_at)
                    values (:id, :notice, 'EMAIL', :state, :due, :now, :now)
                    """).setParameter("id", UUID.randomUUID()).setParameter("notice", notice)
                    .setParameter("state", send ? "PENDING" : "SKIPPED")
                    .setParameter("due", send ? emailAt : null).setParameter("now", now).executeUpdate();
        }
    }

    /** 현재 매칭의 미발송 안내를 취소하고 원장에게 일반 종료 알림만 제공한다. */
    @Override
    public void ended(UUID match, UUID owner, UUID round, Instant now) {
        em.createNativeQuery("""
                update notification_delivery d set delivery_state='SKIPPED', next_attempt_at=null, updated_at=:now
                where d.delivery_state='PENDING' and exists (select 1 from notification n
                    where n.id=d.notification_id and n.case_id=:match and n.kind='NEW_MATCH')
                """).setParameter("match", match).setParameter("now", now).executeUpdate();
        insert(owner, match, "MATCH_ENDED", round, now);
    }

    /** 같은 회차의 같은 수신자에게 중복 알림을 만들지 않는다. */
    private UUID insert(UUID member, UUID match, String kind, UUID event, Instant now) {
        var id = UUID.randomUUID();
        int inserted = em.createNativeQuery("""
                insert into notification (id, recipient_id, event_key, kind, case_id, created_at)
                values (:id, :recipient, :key, :kind, :match, :now)
                on conflict (event_key, recipient_id) do nothing
                """).setParameter("id", id).setParameter("recipient", member).setParameter("key", kind + ":" + event)
                .setParameter("kind", kind).setParameter("match", match).setParameter("now", now).executeUpdate();
        return inserted == 1 ? id : null;
    }
}
