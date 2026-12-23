package baton.batonback.job;

import baton.batonback.job.domain.JobConditions;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobSlot;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 시계에 의존하지 않고 모집 가능 여부와 마감 경계를 검사하기 위한 공고 양식이다. */
public final class JobFixtures {

    /** 검증용 양식을 만드는 정적 메서드만 사용한다. */
    private JobFixtures() {}

    /** 시작일은 협의 가능하고 마감 시각 외 모든 모집 조건은 동일하다. */
    public static JobDetails complete(Instant closesAt) {
        return complete(closesAt, null);
    }

    /** 고정 시작일이 있으면 한국 날짜로 마감일과 비교한다. */
    public static JobDetails complete(Instant closesAt, LocalDate startOn) {
        var conditions = new JobConditions(List.of("ART"), null, List.of("ELEM_LOW", "ELEM_HIGH"),
                "REGULAR", "4719010100", List.of(new JobSlot(2, 900, 1020)), "LONG", startOn, startOn == null,
                null, "HOURLY", 22000L, 30000L, 0, List.of("NONE"), Map.of("teaching", "REQUIRED",
                        "schedule", "REQUIRED", "term", "NEGOTIABLE", "pay", "REQUIRED",
                        "career", "NEGOTIABLE", "duties", "REQUIRED"));
        return new JobDetails("초등 미술 수업", 1, closesAt, false, "수채화 실기 지도", null, conditions);
    }
}
