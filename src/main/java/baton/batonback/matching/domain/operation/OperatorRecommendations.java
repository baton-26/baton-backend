package baton.batonback.matching.domain.operation;

import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import baton.batonback.matching.domain.operation.OperatorRecommendation.Receipt;
import java.util.Optional;
import java.util.UUID;

/** 운영자별 요청 중복 검사와 실제 처리자의 내부 이력을 같은 트랜잭션에서 보존한다. */
public interface OperatorRecommendations {

    /** 첫 저장 전에도 동일한 요청을 직렬화하고 성공한 전송은 기존 응답을 사용한다. */
    Optional<Receipt> previous(UUID actor, OperatorRecommendation request);

    /** 현재 출처가 바뀌어도 이전 직접 추천의 회차와 처리자가 남는다. */
    void record(UUID actor, OperatorRecommendation request, Recommendation next);
}
