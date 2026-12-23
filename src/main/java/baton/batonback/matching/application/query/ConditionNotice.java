package baton.batonback.matching.application.query;

import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import java.util.List;

/** 추천·면접 상세에서 변경한 쪽의 허용된 조건만 비교한다. */
public record ConditionNotice(String changedSide, Values before, Values after) {

    /** 강사의 근무 희망 지역 전체와 다른 단위의 급여는 개인 설정으로 남긴다. */
    public record Values(List<String> subjects, List<String> grades, String workRegionId,
            RecommendationResult.Job job, RecommendationResult.Teacher instructor) {}

    /** 변경자의 이전 값과 현재 값을 같은 공개 범위로 만든다. */
    public static ConditionNotice of(String side, AnonymousSnapshot before, AnonymousSnapshot after) {
        return new ConditionNotice(side, values(side, before), values(side, after));
    }

    /** 자유 입력이나 내부 사본 전체를 반환하지 않는다. */
    private static Values values(String side, AnonymousSnapshot snapshot) {
        if ("OWNER".equals(side)) {
            var job = snapshot.offer();
            return new Values(job.subjects(), job.grades(), job.region(), RecommendationResult.job(snapshot), null);
        }
        return new Values(null, null, null, null, RecommendationResult.instructor(snapshot));
    }
}
