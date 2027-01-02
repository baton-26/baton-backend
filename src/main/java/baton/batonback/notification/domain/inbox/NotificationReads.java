package baton.batonback.notification.domain.inbox;

import baton.batonback.platform.CurrentUser;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 수신자가 읽은 최초 시각만 기록하는 알림함 저장소다. */
public interface NotificationReads {

    /** 본인 알림일 때만 최초 읽음 결과를 돌려준다. */
    Optional<NotificationRead> read(CurrentUser recipient, UUID id, Instant at);

    /** 본인에게 남아 있는 미읽음 알림을 한 번에 처리한다. */
    void readAll(CurrentUser recipient, Instant at);
}
