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

    /** 응답을 마친 사람에게 보낼 예정이던 안내만 중지한다. */
    @Override
    public void answered(UUID round, UUID recipient, Instant now) {
        stopRequests(round, recipient, now);
    }

    /** 면접 조율 시작은 양측의 선택으로 성립한 결과다. */
    @Override
    public void matched(UUID match, UUID round, UUID owner, UUID instructor, Instant now) {
        stopRequests(round, null, now);
        insert(owner, match, "MATCHED", round, now);
        insert(instructor, match, "MATCHED", round, now);
    }

    /** 제외 여부는 일반 면접 취소와 구별하지 않는다. */
    @Override
    public void cancelled(UUID match, UUID recipient, UUID round, Instant now) {
        insert(recipient, match, "INTERVIEW_CANCELLED", round, now);
    }

    /** 종료 사유나 누가 응답했는지 알림에 포함하지 않는다. */
    @Override
    public void ended(UUID match, UUID recipient, UUID round, Instant now) {
        stopRequests(round, null, now);
        insert(recipient, match, "MATCH_ENDED", round, now);
    }

    /** 같은 매칭의 후속 회차에 영향을 주지 않도록 회차별 사건 키로 취소한다. */
    private void stopRequests(UUID round, UUID recipient, Instant now) {
        String filter = recipient == null ? "" : " and n.recipient_id=:recipient";
        var query = em.createNativeQuery("""
                update notification_delivery d set delivery_state='SKIPPED', next_attempt_at=null,
                    lease_until=null, updated_at=:now
                where d.delivery_state='PENDING' and d.notification_id in (
                    select n.id from notification n where n.event_key in (:keys)
                """ + filter + ")")
                .setParameter("keys", List.of("NEW_MATCH:" + round, "RECONFIRM_REQUEST:" + round,
                        "RESPONSE_DUE_SOON:" + round))
                .setParameter("now", now);
        if (recipient != null) query.setParameter("recipient", recipient);
        query.executeUpdate();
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
