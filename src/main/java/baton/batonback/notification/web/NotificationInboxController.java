package baton.batonback.notification.web;

import baton.batonback.notification.application.query.NotificationInbox;
import baton.batonback.notification.application.query.NotificationInbox.Filter;
import baton.batonback.notification.application.query.NotificationInbox.Item;
import baton.batonback.notification.application.query.NotificationInbox.Scope;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 본인의 알림함만 조회한다. 읽음 처리는 조회와 분리한다. */
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
class NotificationInboxController {

    private final NotificationInbox inbox;

    /** 알림함 또는 운영자 홈에 표시할 미읽음 수다. */
    record UnreadCount(long unreadCount) { }

    /** 최근 알림부터 한 페이지를 반환한다. 크기와 필터 형식이 잘못되면 400으로 답한다. */
    @GetMapping
    Slice<Item> list(@AuthenticationPrincipal CurrentUser user,
                     @RequestParam(defaultValue = "ALL") Scope scope,
                     @RequestParam(defaultValue = "ALL") Filter filter,
                     @RequestParam(required = false) UUID cursor,
                     @RequestParam(defaultValue = "10") int size) {
        return inbox.list(user, scope, filter, cursor, size);
    }

    /** 목록을 가져오지 않고도 본인의 미읽음 개수를 확인할 수 있다. */
    @GetMapping("/unread-count")
    UnreadCount count(@AuthenticationPrincipal CurrentUser user,
                      @RequestParam(defaultValue = "ALL") Scope scope) {
        return new UnreadCount(inbox.unreadCount(user, scope));
    }
}
