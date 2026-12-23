package baton.batonback.safety.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 신고 담당자의 검토에 필요한 매칭 진행 이력만 제공한다. */
public interface ReportHistory {

    /** 장소와 연락처, 비공개 메모는 조회하지 않는다. */
    record Entry(String type, Instant at) {}

    /** 매칭 소유권과 실제 조치할 상대를 검증한다. */
    UUID subject(UUID caseId, UUID reporter, UUID targetJob, UUID targetAccount);

    /** 운영자 검토용 진행 순서다. */
    List<Entry> events(UUID id);
}
