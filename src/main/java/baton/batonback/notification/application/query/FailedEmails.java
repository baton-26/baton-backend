package baton.batonback.notification.application.query;

import baton.batonback.notification.domain.delivery.EmailDelivery.Failure;
import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import java.time.Instant;
import java.util.UUID;

/** 운영자가 발송 결과만 확인하는 조회 창구다. */
public interface FailedEmails {

    /** 수신자 식별자, 주소, 메시지와 발송사의 오류 원문을 제공하지 않는다. */
    record Item(UUID id, NotificationKind kind, Failure errorCode, int attemptCount, Instant failedAt) {}

    /** 이메일 중 최종 실패한 건만 최초 등록 시각 내림차순으로 읽는다. */
    Slice<Item> list(CurrentUser user, UUID cursor, int size);
}
