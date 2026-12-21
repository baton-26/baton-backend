package baton.batonback.matching.domain.policy;

import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.ConditionMatch.Reason;
import java.util.List;
import java.util.UUID;

/** 선발과 조회가 함께 쓰는 비교 순서다. 별도 점수나 정렬 전용 열을 저장하지 않는다. */
public record RecommendationRank(Grade grade, List<Gap> gaps, UUID tieBreaker)
        implements Comparable<RecommendationRank> {

    /** 중요한 항목부터 비교하며 같은 개수라면 더 중요한 조건을 만족하는 쪽이 앞선다. */
    public enum Field { PAY, SCHEDULE, REGION, SUBJECT, GRADE, PERIOD, CAREER, DUTIES }

    /** 같은 항목의 원인이 여러 개라도 협의 항목 수는 하나로 센다. */
    public record Gap(Field field, long amount, List<Reason> reasons) {

        /** 추천 시점의 판정 근거를 보존한다. */
        public Gap {
            reasons = List.copyOf(reasons);
        }
    }

    /** 같은 회차에서 순서가 뒤바뀌지 않도록 저장 당시의 차이와 고유 키만 사용한다. */
    public RecommendationRank {
        gaps = List.copyOf(gaps);
    }

    /** 등급, 항목 수, 중요도, 해당 항목의 차이, 고유 번호 순으로 비교한다. */
    @Override
    public int compareTo(RecommendationRank other) {
        int result = grade.compareTo(other.grade);
        if (result == 0) result = Integer.compare(gaps.size(), other.gaps.size());
        if (result == 0) result = Integer.compare(importance(), other.importance());
        if (result == 0) {
            for (Field field : Field.values()) {
                result = Long.compare(gap(field), other.gap(field));
                if (result != 0) return result;
            }
        }
        return result == 0 ? tieBreaker.compareTo(other.tieBreaker) : result;
    }

    /** 급여부터 수업 외 업무까지 각 불일치 여부를 상위 비트부터 순서대로 놓는다. */
    private int importance() {
        int mask = 0;
        for (Gap gap : gaps) mask |= 1 << (Field.values().length - 1 - gap.field().ordinal());
        return mask;
    }

    /** 같은 조건 간에만 분·원·개월 등 각 항목의 단위를 비교한다. */
    private long gap(Field field) {
        for (Gap gap : gaps) if (gap.field() == field) return gap.amount();
        return 0;
    }
}
