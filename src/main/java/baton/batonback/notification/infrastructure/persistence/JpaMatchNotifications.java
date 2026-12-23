package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.account.api.AccountContact;
import baton.batonback.notification.api.MatchNotifications;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 추천 알림에는 회원과 매칭 참조만 남기고 메일 주소와 조건은 복사하지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaMatchNotifications implements MatchNotifications {

    private static final String REMINDER = "RESPONSE_DUE_SOON";

    private final EntityManager em;
    private final AccountContact contacts;

    /** 서비스 안 알림은 항상 만들고 채널별 전달 여부만 분리한다. */
    @Override
    public void recommended(UUID match, UUID round, UUID owner, UUID instructor, Instant now, Instant emailAt) {
        for (UUID member : List.of(owner, instructor)) {
            request(member, match, "NEW_MATCH", round, now, emailAt);
        }
    }

    /** 한 회차의 모든 미응답자 알림을 함께 커밋하므로 사건 키 하나로 처리 여부를 확인한다. */
    @Override
    public Set<UUID> reminded(List<UUID> rounds) {
        if (rounds.isEmpty()) return Set.of();
        var keys = rounds.stream().map(round -> REMINDER + ":" + round).toList();
        List<?> ids = em.createNativeQuery("""
                select distinct cast(split_part(event_key, ':', 2) as uuid)
                from notification where event_key in (:keys)
                """).setParameter("keys", keys).getResultList();
        return ids.stream().map(UUID.class::cast).collect(Collectors.toSet());
    }

    /** 동일 회차와 수신자의 중복은 알림 고유 제약으로도 막는다. */
    @Override
    public boolean remind(UUID match, UUID round, UUID recipient, Instant now, Instant emailAt) {
        return request(recipient, match, REMINDER, round, now, emailAt);
    }

    /** 도착과 기한 안내 모두 수신 설정과 기한 전 발송 가능 여부를 반영한다. */
    private boolean request(UUID member, UUID match, String kind, UUID round, Instant now, Instant emailAt) {
        var notice = insert(member, match, kind, round, now);
        if (notice == null) return false;
        boolean send = emailAt != null && contacts.canReceiveRecommendation(member);
        em.createNativeQuery("""
                insert into notification_delivery
                    (id, notification_id, channel, delivery_state, next_attempt_at, created_at, updated_at)
                values (:id, :notice, 'EMAIL', :state, :due, :now, :now)
                """).setParameter("id", UUID.randomUUID()).setParameter("notice", notice)
                .setParameter("state", send ? "PENDING" : "SKIPPED")
                .setParameter("due", send ? emailAt : null).setParameter("now", now).executeUpdate();
        return true;
    }

    /** 응답을 마친 사람에게 보낼 예정이던 안내만 중지한다. */
    @Override
    public void answered(UUID match, UUID round, UUID recipient, Instant now) {
        stopRequests(match, round, recipient, now);
    }

    /** 종료와 회차 교체 모두 동일한 범위에서 발송을 중단한다. */
    @Override
    public void stopRequests(UUID match, UUID round, Instant now) {
        stopRequests(match, round, null, now);
    }

    /** 면접 조율 시작은 양측의 선택으로 성립한 결과다. */
    @Override
    public void matched(UUID match, UUID round, UUID owner, UUID instructor, Instant now) {
        stopRequests(match, round, now);
        insert(owner, match, "MATCHED", round, now);
        insert(instructor, match, "MATCHED", round, now);
    }

    /** 면접의 일정 회차는 추천 회차와 별개다. */
    @Override
    public void selectSlot(UUID match, int version, UUID instructor, Instant now) {
        insert(instructor, match, "SLOT_SELECT_REQUEST", match + ":" + version, now);
    }

    /** 새 후보가 필요하다는 사실만 원장에게 알린다. */
    @Override
    public void requestNewSlots(UUID match, int version, UUID owner, Instant now) {
        insert(owner, match, "SLOT_REPROPOSE_REQUEST", match + ":" + version, now);
    }

    /** 수신자가 동일해도 실제 진행 이력이 다르면 별개의 결정이다. */
    @Override
    public void interview(UUID match, UUID event, UUID recipient, InterviewNotice kind, Instant now) {
        insert(recipient, match, kind.name(), event, now);
    }

    /** 제외 여부는 일반 면접 취소와 구별하지 않는다. */
    @Override
    public void cancelled(UUID match, UUID recipient, UUID round, Instant now) {
        insert(recipient, match, "INTERVIEW_CANCELLED", round, now);
    }

    /** 종료 사유나 누가 응답했는지 알림에 포함하지 않는다. */
    @Override
    public void ended(UUID match, UUID recipient, UUID round, Instant now) {
        insert(recipient, match, "MATCH_ENDED", round, now);
    }

    /** 같은 매칭의 후속 회차에 영향을 주지 않도록 회차별 사건 키로 취소한다. */
    private void stopRequests(UUID match, UUID round, UUID recipient, Instant now) {
        String filter = recipient == null ? "" : " and n.recipient_id=:recipient";
        var query = em.createNativeQuery("""
                update notification_delivery d set delivery_state='SKIPPED', next_attempt_at=null,
                    lease_until=null, updated_at=:now
                where d.delivery_state='PENDING' and d.notification_id in (
                    select n.id from notification n where n.case_id=:match and n.event_key in (:keys)
                """ + filter + ")")
                .setParameter("match", match)
                .setParameter("keys", List.of("NEW_MATCH:" + round, "RECONFIRM_REQUEST:" + round,
                        REMINDER + ":" + round))
                .setParameter("now", now);
        if (recipient != null) query.setParameter("recipient", recipient);
        query.executeUpdate();
    }

    /** 같은 회차의 같은 수신자에게 중복 알림을 만들지 않는다. */
    private UUID insert(UUID member, UUID match, String kind, UUID event, Instant now) {
        return insert(member, match, kind, event.toString(), now);
    }

    /** 알림 종류와 해당 회차의 식별자로 사건 키를 만든다. */
    private UUID insert(UUID member, UUID match, String kind, String event, Instant now) {
        var id = UUID.randomUUID();
        int inserted = em.createNativeQuery("""
                insert into notification (id, recipient_id, event_key, kind, case_id, created_at)
                values (:id, :recipient, :key, :kind, :match, :now)
                on conflict (event_key, recipient_id) do nothing
                """).setParameter("id", id).setParameter("recipient", member).setParameter("key", kind + ":" + event)
                .setParameter("kind", kind).setParameter("match", match).setParameter("now", now).executeUpdate();
        return inserted == 1 ? id : null;
    }

    /** 이전 회차의 발송 대기와 구분되는 새 회차 키를 사용한다. */
    @Override
    public void reconfirm(UUID match, UUID round, UUID recipient, Instant now, Instant emailAt) {
        request(recipient, match, "RECONFIRM_REQUEST", round, now, emailAt);
    }

    /** 알림에는 매칭 참조만 남기고 상대 응답은 넣지 않는다. */
    @Override
    public void conditionEnded(UUID match, UUID round, UUID recipient, Instant now) {
        insert(recipient, match, "CONDITION_ENDED", round, now);
    }
}
