package baton.batonback.job.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** 모집 중 공고에서 익명 조건과 추천 자격 판단에 필요한 값만 반환한다. */
public interface RecommendationJobs {

    /** 재추천 자격을 더 이상 확인할 필요가 없는 최종 종료 공고만 반환한다. */
    Set<UUID> closedJobs(List<UUID> ids);

    /** 게시판 공개 여부와 무관하게 마감 전 공고를 ID 순서로 읽는다. */
    List<UUID> openAfter(UUID cursor, Instant now, int limit);

    /** 초안·중지·종료 또는 마감된 공고와 불완전한 공고는 반환하지 않는다. */
    Optional<Opening> findOpen(UUID id, Instant now);

    /** 학원 제외 처리에 사용할 공고의 학원 번호다. */
    UUID academyOf(UUID jobId);

    /** 학원의 식별 정보가 변경되면 모집이 멈춘 기존 공고까지 함께 검사한다. */
    List<UUID> jobsOf(UUID academyId);

    /** 매주 반복되는 한 근무 구간이다. */
    record Slot(int weekday, int startMin, int endMin) {}

    /** 공고의 버전과 익명 근무 조건이다. 자유 입력 문구는 전송하지 않는다. */
    record Opening(UUID id, UUID academyId, int version, Instant changedAt, Instant closesAt,
            List<String> subjects, List<String> grades, String workType, String region, List<Slot> slots,
            String term, LocalDate start, boolean flexibleStart, LocalDate end, String payUnit,
            long payMin, long payMax, int career, List<String> duties, Map<String, String> adjustments) {}

    /** 모집이나 구직을 잠시 중지한 상대도 기존 매칭의 조건 대조에 포함한다. */
    Opening forChange(UUID id);

    /** 신규 추천 직전에 조건 저장과의 순서만 보장한다. 다른 추천끼리는 동시에 진행할 수 있다. */
    boolean share(UUID id);
}
