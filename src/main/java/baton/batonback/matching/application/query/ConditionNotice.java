package baton.batonback.matching.application.query;

import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.policy.RecommendationRank.Field;
import java.util.List;

/** 추천·면접 상세에서 변경한 쪽의 허용된 조건만 비교한다. */
public record ConditionNotice(String changedSide, Values before, Values after,
        boolean regionsChanged, boolean payPreferencesChanged) {

    /** 강사의 근무 희망 지역 전체와 다른 단위의 급여는 개인 설정으로 남긴다. */
    public record Values(List<String> subjects, List<String> grades, String workRegionId,
            RecommendationResult.Job job, RecommendationResult.Teacher instructor, Boolean acceptsWorkRegion) {}

    /** 변경자의 이전 값과 현재 값을 같은 공개 범위로 만든다. */
    public static ConditionNotice of(String side, AnonymousSnapshot before, AnonymousSnapshot after) {
        return of(side, before, after, accepts(before), accepts(after));
    }

    /** 추천 대조 결과에서 이 공고의 근무 지역에 대한 수용 여부만 확인한다. */
    private static boolean accepts(AnonymousSnapshot snapshot) {
        return snapshot.gaps().stream().noneMatch(gap -> gap.field() == Field.REGION);
    }

    /** 별도의 추천 순위가 없는 면접도 실제 대조 결과로 지역 적합 여부를 안내한다. */
    public static ConditionNotice of(String side, AnonymousSnapshot before, AnonymousSnapshot after,
            boolean acceptedBefore, boolean acceptedAfter) {
        boolean teacher = "INSTRUCTOR".equals(side);
        return new ConditionNotice(side, values(side, before, acceptedBefore), values(side, after, acceptedAfter),
                teacher && !before.preference().regions().equals(after.preference().regions()),
                teacher && !before.preference().minimumPay().equals(after.preference().minimumPay()));
    }

    /** 자유 입력이나 내부 사본 전체를 반환하지 않는다. */
    private static Values values(String side, AnonymousSnapshot snapshot, boolean accepts) {
        if ("OWNER".equals(side)) {
            var job = snapshot.offer();
            return new Values(job.subjects(), job.grades(), job.region(), RecommendationResult.job(snapshot), null, null);
        }
        return new Values(null, null, null, null, RecommendationResult.instructor(snapshot), accepts);
    }
}
