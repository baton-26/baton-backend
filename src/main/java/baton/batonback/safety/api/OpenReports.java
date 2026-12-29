package baton.batonback.safety.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 접수와 검토 단계의 신고 번호와 접수 시각만 운영 현황에 전달한다. */
public interface OpenReports {

    /** 상세 화면으로 이동하고 대기 시간을 계산하는 데 필요한 항목이다. */
    record Report(UUID id, String reportNo, Instant createdAt) {}

    /** 한 시점의 대상을 UUID 오름차순으로 나누어 읽는다. */
    List<Report> openReports(UUID after, int limit);
}
