package baton.batonback.notification.infrastructure.query;

import baton.batonback.notification.application.query.NotificationInbox;
import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.notification.domain.inbox.NotificationKind.Category;
import baton.batonback.notification.infrastructure.InboxVisibility;
import baton.batonback.notification.infrastructure.PrivacyFailureKey;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 수신자, 생성 시각 내림차순, ID 오름차순으로 구성된 알림함 인덱스와 순서를 맞춘다. */
@Repository
@RequiredArgsConstructor
@Transactional(readOnly = true)
class JpaNotificationInbox implements NotificationInbox {

    private static final List<String> RECOMMENDATIONS = NotificationKind.codesFor(Category.RECOMMENDATION);
    private static final List<String> INTERVIEWS = NotificationKind.codesFor(Category.INTERVIEW);
    // 분류되지 않은 코드도 일반 계정 안내로 표시하므로 나머지 두 탭만 제외한다.
    private static final List<String> NON_ACCOUNT = Stream.concat(RECOMMENDATIONS.stream(), INTERVIEWS.stream()).toList();

    private final EntityManager em;

    /** 문구를 만들기 위해 필요한 값만 읽는 내부 조회 결과다. */
    private record Row(UUID id, String kind, String failureKey, Instant createdAt, Instant readAt) {

        /** 내부 문자열을 그대로 응답하지 않는다. */
        Item item() {
            return Item.of(id, kind, PrivacyFailureKey.jobOf(failureKey), createdAt, readAt);
        }
    }

    /** 커서도 같은 회원의 알림이어야 한다. 읽음 상태가 바뀌어도 기준 시각은 유지된다. */
    @Override
    public Slice<Item> list(CurrentUser user, Scope scope, Filter filter, UUID cursor, int size) {
        var visibility = InboxVisibility.forQuery(user, scope);
        int limit = Slice.limit(size);
        String category = switch (filter) {
            case ALL -> "";
            case UNREAD -> " and n.readAt is null";
            case RECOMMENDATION, INTERVIEW -> " and n.kind in :kinds";
            case ACCOUNT -> " and n.kind not in :kinds";
        };
        String after = cursor == null ? "" : """
                 and exists (select c.id from NotificationJpaEntity c
                    where c.id = :cursor and c.recipientId = :recipient%s
                    and (n.createdAt < c.createdAt or (n.createdAt = c.createdAt and n.id > c.id)))
                """.formatted(visibility.cursorCondition());
        var query = em.createQuery("""
                select n.id, n.kind, case when n.kind = 'PRIVACY_CLEANUP_FAILED' then n.eventKey else null end,
                    n.createdAt, n.readAt from NotificationJpaEntity n
                where n.recipientId = :recipient
                """ + visibility.condition() + category + after + " order by n.createdAt desc, n.id asc", Row.class)
                .setParameter("recipient", user.id()).setMaxResults(limit);
        if (cursor != null) query.setParameter("cursor", cursor);
        switch (filter) {
            case RECOMMENDATION -> query.setParameter("kinds", RECOMMENDATIONS);
            case INTERVIEW -> query.setParameter("kinds", INTERVIEWS);
            case ACCOUNT -> query.setParameter("kinds", NON_ACCOUNT);
            default -> { }
        }
        var items = query.getResultList().stream().map(Row::item).toList();
        return Slice.from(items, size, Item::id);
    }

    /** 다른 수신자나 이미 읽은 알림을 제외하고 DB에서 집계한다. */
    @Override
    public long unreadCount(CurrentUser user, Scope scope) {
        var visibility = InboxVisibility.forQuery(user, scope);
        return em.createQuery("""
                select count(n) from NotificationJpaEntity n
                where n.recipientId = :recipient and n.readAt is null
                """ + visibility.condition(), Long.class).setParameter("recipient", user.id()).getSingleResult();
    }
}
