package baton.batonback.job.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 운영 조회에 필요한 공고 정보만 전달한다. 학원 ID는 승인 확인에만 사용한다. */
public interface OperatorJobs {

    /** 한정된 코드와 금액으로 구성한 모집 공고다. */
    record Row(UUID id, int publicNo, UUID academyId, String workRegionId, String workType,
            String payUnit, long payMin, long payMax, List<String> subjects, List<String> grades,
            Instant openedAt, Instant closesAt) {}

    /** 게시판 공개 여부와 관계없이 마감 전 모집 공고를 순서대로 읽는다. */
    List<Row> open(Integer publicNo, UUID cursor, Instant now, int limit);

    /** 상세 조회에도 목록과 같은 모집 기준을 적용한다. */
    Optional<Row> findOpen(UUID id, Instant now);

    /** 수정 전후의 자유 입력 원문과 처리자 정보를 제외한 공고 이력이다. */
    record Event(String type, Instant occurredAt) {}

    /** 공고 상태와 조건 변경 이력을 최근 순서로 읽는다. */
    List<Event> history(UUID id, int limit);
}
