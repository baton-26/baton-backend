package baton.batonback.matching.application.query;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 운영자에게 보여 줄 현재 추천 회차와 같은 회차의 면접만 읽는다. */
public interface OperatorMatchViews {

    /** 응답 중에는 이전 추천 회차의 면접을 현재 일정으로 표시하지 않는다. */
    enum Stage { RESPONDING, SCHEDULING, CONFIRMED, HIRING, CLOSED }

    /** 종료 시각과 지연 기준은 전체 요청에서 한 번만 정한다. */
    record Filter(UUID id, UUID jobId, Integer matchNo, Stage stage, Boolean delayed, Boolean past,
            UUID cursor, Instant now, Instant delayCutoff) {}

    /** 원장·강사의 ID와 의사 원문, 상세 장소를 조회하지 않는 자료형이다. */
    record Row(UUID id, UUID jobId, Integer matchNo, Integer roundNo, String stage, String outcome,
            Integer scheduleVersion, UUID slotId, Instant startAt, Instant endAt, String heldStatus,
            Instant waitingSince, Boolean delayed, Boolean past) {}

    /** 검색 조건을 먼저 적용한 뒤 매칭 UUID 순으로 자른다. */
    List<Row> find(Filter filter, int limit);

    /** 운영 이력은 원본 JSON을 제외한다. */
    record Event(String type, Instant occurredAt) {}

    /** 최근 사건부터 제한된 수만 조회한다. */
    List<Event> history(UUID caseId, int limit);
}
