package baton.batonback.notification;

import baton.batonback.AuthenticatedApiSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/** 실제 로그인 필터와 수신자별로 구분되는 알림을 사용하는 API 테스트 기반이다. */
abstract class NotificationApiSupport extends AuthenticatedApiSupport {

    protected static final String PATH = "/api/v1/notifications";
    protected static final Instant AT = Instant.parse("2026-12-20T05:00:00Z");

    /** 여러 알림을 같은 시각에 기록할 수 있도록 테스트에서 생성 시각과 ID를 지정한다. */
    protected UUID put(UUID recipient, UUID id, String kind, Instant createdAt) {
        db.update("""
                insert into notification (id,recipient_id,event_key,kind,created_at)
                values (?,?,?,?,?)
                """, id, recipient, "private-event:" + id, kind, Timestamp.from(createdAt));
        return id;
    }

    /** 처음 읽은 시각을 DB에서 직접 확인한다. */
    protected Instant readAt(UUID id) {
        Timestamp value = db.queryForObject("select read_at from notification where id=?", Timestamp.class, id);
        return value == null ? null : value.toInstant();
    }
}
