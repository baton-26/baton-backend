package baton.batonback.matching.domain.operation;

import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 운영자가 확인한 익명 후보와 공고·프로필의 조건 버전을 고정한 전송 요청이다. */
public record OperatorRecommendation(UUID jobId, UUID candidateId, int jobVersion, int instructorVersion,
        UUID requestId) {

    /** 누락된 버전이나 요청 ID로 재검사를 생략하지 못하게 한다. */
    public OperatorRecommendation {
        if (jobId == null || candidateId == null || jobVersion < 1 || instructorVersion < 1 || requestId == null) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
    }

    /** 한쪽이라도 변경되면 최신 조건을 다시 비교한 뒤 새로 전송해야 한다. */
    public void requireVersions(int job, int instructor) {
        if (job != jobVersion || instructor != instructorVersion) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 원래 추천의 식별자와 응답 기한만 반환한다. 이후 회차의 상태는 포함하지 않는다. */
    public record Receipt(UUID caseId, int matchNo, UUID roundId, int roundNo, Instant expiresAt) {

        /** 이번에 저장한 추천 결과로 재전송 시에도 동일한 응답을 만든다. */
        public static Receipt from(Recommendation next) {
            return new Receipt(next.match().id(), next.match().number(), next.round().id(),
                    next.round().sequence(), next.round().window().expiresAt());
        }
    }
}
