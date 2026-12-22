package baton.batonback.matching.application.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 현재 일정 회차의 후보가 모두 만료된 면접을 찾는다. */
public interface InterviewDeadlines {

    /** 조회 후 일정이 바뀌었는지 비교할 기준이다. */
    record Target(UUID caseId, int version) {}

    /** 이미 다른 서버가 실행 중이라면 이번 점검은 건너뛴다. */
    boolean tryStart();

    /** 후보를 제시한 적이 없거나 이미 안내한 회차는 제외한다. */
    List<Target> due(Instant cutoff, UUID after, int limit);

    /** 결정 전 안내 기한이나 채용 무응답 확정 기한에 도달한 건을 찾는다. */
    List<UUID> hiringDue(Instant cutoff, Instant remindBefore, UUID after, int limit);
}
