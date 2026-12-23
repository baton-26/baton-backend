package baton.batonback.matching.domain.policy;

import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.RecommendationRank.Field;
import baton.batonback.matching.domain.policy.RecommendationRank.Gap;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 저장과 조회가 같은 순서를 사용하며 임의의 목록 순서에 기대지 않는다. */
class RecommendationRankTests {

    /** 등급, 개수, 중요도, 실제 차이, 동점자의 고유 키 순으로 정렬한다. */
    @Test
    void prioritizesExactThenNearThenFewerAndSmallerDifferences() {
        var id = new UUID(0, 1);
        var pay = new Gap(Field.PAY, 2000, List.of());
        var career = new Gap(Field.CAREER, 1, List.of());
        var farther = new Gap(Field.CAREER, 3, List.of());
        var ranks = List.of(new RecommendationRank(Grade.EXACT, List.of(), id),
                new RecommendationRank(Grade.PAY_NEAR, List.of(pay), id),
                new RecommendationRank(Grade.CHECK_NEEDED, List.of(career), id),
                new RecommendationRank(Grade.CHECK_NEEDED, List.of(career), new UUID(0, 2)),
                new RecommendationRank(Grade.CHECK_NEEDED, List.of(farther), id),
                new RecommendationRank(Grade.CHECK_NEEDED, List.of(pay), id),
                new RecommendationRank(Grade.CHECK_NEEDED, List.of(pay, career), id));
        assertThat(ranks.reversed().stream().sorted().toList()).isEqualTo(ranks);
    }
}
