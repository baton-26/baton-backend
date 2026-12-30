package baton.batonback.matching.application.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 매칭 종료 시각을 기준으로 파기할 자료만 잠근다. */
public interface MatchCleanup {

    /** 보관 기한이 지난 매칭과 재추천 여부를 확인할 공고 번호다. */
    record Ended(UUID id, UUID job, boolean currentExpired) {}

    /** 공개 동의가 남은 채용 확정 건을 찾는다. */
    List<UUID> lockDisclosures(Instant before);

    /** 종료된 면접의 장소와 기한이 지난 추천·상담 원문을 제거한다. */
    void eraseConditions(Instant before, Instant hiredBefore);

    /** 신고 기한이 끝난 매칭을 정렬하여 잠근다. */
    List<Ended> lockEnded(Instant before, UUID after, int limit);

    /** 새 매칭의 현재 회차는 그대로 두고 90일이 지난 과거 묶음만 지운다. */
    void clearArchived(List<UUID> cases, Instant before);

    /** 다시 추천할 수 있는 공고에는 동일 조합의 중복 추천 방지 정보만 남긴다. */
    void clearHistory(List<UUID> cases, List<UUID> retired);
}
