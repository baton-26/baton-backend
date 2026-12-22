package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.Hiring;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 이미 일정을 마친 면접에서 당사자가 볼 수 있는 상태만 조회한다. */
public interface HiringViews {

    /** 보고자·사유와 상대 개인정보는 애초에 조회하지 않는다. */
    record Row(UUID id, int number, String outcome, Instant due, Instant confirmed) {

        /** 결과 미입력도 하나의 조회 가능한 상태다. */
        HiringResult result() {
            return HiringResult.of(id, number, outcome == null ? null : Hiring.Outcome.valueOf(outcome), due, confirmed);
        }
    }

    /** 확정한 결과가 진행 중인 면접 목록에서 사라져도 별도 조회할 수 있다. */
    List<Row> results(Viewer viewer, UUID id, UUID after, int limit);
}
