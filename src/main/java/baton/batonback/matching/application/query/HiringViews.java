package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.Hiring;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 이미 일정을 마친 면접에서 당사자가 볼 수 있는 상태만 조회한다. */
public interface HiringViews {

    /** 보고자·사유와 상대 개인정보는 애초에 조회하지 않는다. */
    record Row(UUID id, UUID roundId, UUID jobRequestId, int number, String outcome, Instant due, Instant confirmed,
            Instant disputed) {

        /** 원장 본인의 결과에만 연결된 공고를 붙인다. 미입력 결과도 같은 규칙을 따른다. */
        HiringResult result(Viewer viewer, Instant now) {
            var summary = HiringResult.of(id, roundId, number, outcome == null ? null : Hiring.Outcome.valueOf(outcome),
                    due, confirmed, disputed, now);
            return viewer.owner() ? new HiringResult.Owner(summary, jobRequestId) : summary;
        }
    }

    /** 확정한 결과가 진행 중인 면접 목록에서 사라져도 별도 조회할 수 있다. */
    List<Row> results(Viewer viewer, UUID id, UUID after, int limit);

    /** 운영자 목록도 사건 식별자와 시각 외에 당사자 원문이나 근거를 노출하지 않는다. */
    record Dispute(UUID id, int matchNo, Instant reportedAt, Instant disputedAt) {}

    /** 이의가 접수되어 아직 운영자가 결정하지 않은 매칭만 찾는다. */
    List<Dispute> pending(UUID after, int limit);
}
