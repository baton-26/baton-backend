package baton.batonback.academy.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 신청자와 제출 서류를 제외한 학원 검수 대기열만 운영 현황에 전달한다. */
public interface PendingVerifications {

    /** 상세 화면으로 이동하고 대기 시간을 계산하는 데 필요한 항목이다. */
    record Verification(UUID id, Instant submittedAt) {}

    /** 한 시점의 대상을 UUID 오름차순으로 나누어 읽는다. */
    List<Verification> pendingVerifications(UUID after, int limit);
}
