package baton.batonback.notification.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 실패한 이메일의 발송 번호와 시각, 표준 오류 코드만 운영 현황에 전달한다. */
public interface FailedDeliveries {

    /** 상세 화면으로 이동하고 대기 시간을 계산하는 데 필요한 항목이다. */
    record Delivery(UUID id, Instant failedAt, String errorCode) {}

    /** 한 시점의 대상을 UUID 오름차순으로 나누어 읽는다. */
    List<Delivery> failedDeliveries(UUID after, int limit);
}
