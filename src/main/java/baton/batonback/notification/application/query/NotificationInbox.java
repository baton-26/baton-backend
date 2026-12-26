package baton.batonback.notification.application.query;

import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.notification.domain.inbox.NotificationKind.Category;
import baton.batonback.shared.Slice;
import java.time.Instant;
import java.util.UUID;

/** 로그인한 수신자의 알림 목록과 전체 미읽음 개수를 각각 조회한다. */
public interface NotificationInbox {

    /** 한 번에 선택할 수 있는 알림함 탭이다. */
    enum Filter { ALL, UNREAD, RECOMMENDATION, INTERVIEW, ACCOUNT }

    /** 상대방, 수신자 또는 내부 사건 식별자를 담지 않는 목록 항목이다. */
    record Item(UUID id, NotificationKind kind, Category category, String title, String summary,
                Instant createdAt, Instant readAt) {

        /** DB의 자유 형식 코드 대신 공개 가능한 알림 정보만 조합한다. */
        public static Item of(UUID id, String code, Instant createdAt, Instant readAt) {
            var kind = NotificationKind.from(code);
            return new Item(id, kind, kind.category(), kind.title(), kind.summary(), createdAt, readAt);
        }
    }

    /** 마지막으로 확인한 항목 다음부터 최신순으로 조회한다. */
    Slice<Item> list(UUID recipient, Filter filter, UUID cursor, int size);

    /** 현재 필터나 페이지 범위와 무관하게 수신자 전체에서 센다. */
    long unreadCount(UUID recipient);
}
