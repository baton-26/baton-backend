package baton.batonback.notification.application.command;

import baton.batonback.notification.domain.inbox.NotificationRead;
import baton.batonback.notification.domain.inbox.NotificationReads;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 로그인한 수신자의 알림함만 변경한다. 이메일 발송 상태는 유지한다. */
@Service
@Transactional
@RequiredArgsConstructor
public class ReadNotifications {

    private final NotificationReads reads;
    private final Clock clock;

    /** 다른 사람의 알림과 존재하지 않는 알림을 구분하지 않는다. */
    public NotificationRead one(CurrentUser user, UUID id) {
        return reads.read(user.id(), id, clock.instant())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
    }

    /** 현재 표시 중인 탭에 관계없이 본인의 알림 전체를 처리한다. */
    public void all(CurrentUser user) {
        reads.readAll(user.id(), clock.instant());
    }
}
