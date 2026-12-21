package baton.batonback.matching.application.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 기한 점검 작업은 처리 후보만 읽고, 변경 직전에 최신 회차를 다시 확인한다. */
public interface ResponseDeadlines {

    /** 같은 기한의 회차를 빠짐없이 읽기 위해 회차 ID를 두 번째 정렬 키로 쓴다. */
    record Target(UUID caseId, UUID roundId, Instant sentAt, Instant expiresAt) {}

    /** 실행 중인 다른 서버가 있으면 대기하지 않는다. */
    boolean tryStart();

    /** 지정한 기한까지의 열린 미응답 회차를 시간순으로 읽는다. */
    List<Target> due(Instant until, Target after, int limit);
}
