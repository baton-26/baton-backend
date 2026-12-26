package baton.batonback.notification.web;

import baton.batonback.notification.application.command.ReadNotifications;
import baton.batonback.notification.domain.inbox.NotificationRead;
import baton.batonback.platform.CurrentUser;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 수신자 본인의 읽음 요청만 받으며 이동할 주소를 클라이언트가 지정할 수 없다. */
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
class NotificationReadController {

    private final ReadNotifications reads;

    /** 본인 알림의 읽은 시각과 이동 정보를 돌려준다. 볼 수 없으면 404로 답한다. */
    @PostMapping("/{id}/read")
    NotificationRead read(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return reads.one(user, id);
    }

    /** 읽을 알림이 없어도 성공으로 처리한다. */
    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void readAll(@AuthenticationPrincipal CurrentUser user) {
        reads.all(user);
    }
}
