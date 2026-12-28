package baton.batonback.matching.application.query;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 공고별 추천 자리 점유와 마지막으로 자리가 비워진 시각을 집계한다. */
public interface JobActivity {

    /** 누적 매칭 조합 수는 같은 강사와의 여러 회차를 한 번만 센다. */
    record Counts(long total, long active, Instant lastReleasedAt) {}

    /** 매칭이 전혀 없는 공고는 결과에서 빠진다. */
    Map<UUID, Counts> byJob(List<UUID> ids);
}
