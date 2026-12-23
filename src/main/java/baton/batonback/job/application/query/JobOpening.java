package baton.batonback.job.application.query;

import baton.batonback.job.api.RecommendationJobs.Opening;
import baton.batonback.job.api.RecommendationJobs.Slot;
import baton.batonback.job.domain.JobRequest;

/** 신규 추천과 변경 대조에 동일한 익명 조건만 전달한다. */
public final class JobOpening {

    /** 변환 함수만 제공한다. */
    private JobOpening() {}

    /** 상세 주소나 자유 입력 원문은 제외한다. */
    public static Opening from(JobRequest job) {
        var c = job.details().conditions();
        var slots = c.slots().stream().map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList();
        return new Opening(job.id(), job.academyId(), job.conditionVersion(), job.conditionChangedAt(),
                job.details().closesAt(), c.subjects(), c.grades(), c.workType(), c.workRegionId(), slots,
                c.termType(), c.startOn(), c.startNegotiable(), c.endOn(), c.payUnit(), c.payMin(), c.payMax(),
                c.minCareerMonths(), c.extraDuties(), c.adjustments());
    }
}
