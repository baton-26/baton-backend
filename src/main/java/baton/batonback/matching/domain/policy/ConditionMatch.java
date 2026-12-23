package baton.batonback.matching.domain.policy;

import java.util.List;
import java.util.Optional;

/** 공고와 강사 한 쌍의 조건 대조 결과다. 후보 자격과 실제 추천 생성은 별도로 검사한다. */
public record ConditionMatch(List<Difference> differences) {

    /** 추천 가능한 조합에만 부여하는 match_round.match_grade의 세 가지 표시다. */
    public enum Grade {
        EXACT, PAY_NEAR, CHECK_NEEDED
    }

    /** 불일치의 원인을 상대방의 식별 정보나 자유 입력 문구 없이 나타낸다. */
    public enum Reason {
        NO_COMMON_TEACHING, PARTIAL_TEACHING, OTHER_SUBJECT,
        NO_COMMON_TIME, PARTIAL_TIME,
        PAY_UNIT_MISSING, PAY_WITHIN_TEN_PERCENT, PAY_ABOVE_TEN_PERCENT,
        WORK_TYPE, REGION, CAREER, DUTIES,
        PERIOD_TYPE, NO_COMMON_PERIOD, START_DATE, END_DATE
    }

    /** 해당 차이로 추천이 막히는지, 조율하거나 확인할 수 있는지 나타낸다. */
    public record Difference(Reason reason, boolean blocking) {
    }

    /** 다음 후보의 대조 결과와 섞이지 않게 판정 시점의 사본을 보관한다. */
    public ConditionMatch {
        differences = List.copyOf(differences);
    }

    /** 한 항목이라도 필수 조건에 걸리면 다른 항목의 일치 여부와 무관하게 제외한다. */
    public boolean eligible() {
        return differences.stream().noneMatch(Difference::blocking);
    }

    /** 급여만 10% 이내로 어긋난 경우에만 급여 근접으로 표시한다. 제외된 조합에는 표시가 없다. */
    public Optional<Grade> grade() {
        if (!eligible()) {
            return Optional.empty();
        }
        if (differences.isEmpty()) {
            return Optional.of(Grade.EXACT);
        }
        if (differences.size() == 1 && differences.getFirst().reason() == Reason.PAY_WITHIN_TEN_PERCENT) {
            return Optional.of(Grade.PAY_NEAR);
        }
        return Optional.of(Grade.CHECK_NEEDED);
    }
}
