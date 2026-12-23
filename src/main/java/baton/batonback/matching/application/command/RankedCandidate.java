package baton.batonback.matching.application.command;

import baton.batonback.job.api.RecommendationJobs.Opening;
import baton.batonback.instructor.api.RecommendationInstructors.Profile;
import baton.batonback.matching.application.query.Candidate;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Offer;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Period;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Preference;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Slot;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Teaching;
import baton.batonback.matching.domain.policy.RecommendationGaps;
import baton.batonback.matching.domain.policy.RecommendationRank;

/** 선발 때 한 번만 순위를 계산한다. 실제 저장 사본은 잠금 이후 다시 확인한 조건으로 만든다. */
record RankedCandidate(Candidate candidate, RecommendationRank rank) {

    /** 동일 공고의 동점자는 강사 번호로 순서를 고정한다. 번호는 매칭 밖으로 전달하지 않는다. */
    static RankedCandidate of(Candidate candidate) {
        return new RankedCandidate(candidate, new RecommendationRank(candidate.comparison().grade().orElseThrow(),
                snapshot(candidate).gaps(), candidate.instructor().id()));
    }

    /** 허용한 값만 명시적으로 복사해 모듈의 조회 계약이 바뀌어도 공개 범위를 유지한다. */
    static AnonymousSnapshot snapshot(Candidate candidate) {
        var offer = offer(candidate.job());
        var preference = preference(candidate.instructor());
        return new AnonymousSnapshot(offer, preference, RecommendationGaps.from(candidate.comparison(), offer, preference));
    }

    /** 공고에서 비교 가능한 값만 복사한다. */
    static Offer offer(Opening j) {
        return new Offer(j.subjects(), j.grades(), j.workType(), j.region(),
                j.slots().stream().map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList(),
                new Period(j.term(), j.start(), j.flexibleStart(), j.end()), j.payUnit(), j.payMin(),
                j.payMax(), j.career(), j.duties(), j.adjustments());
    }

    /** 강사의 희망 조건과 시간표를 비교 형식으로 바꾼다. */
    static Preference preference(Profile p) {
        return new Preference(p.teaching().stream().map(t -> new Teaching(t.subject(), t.grade())).toList(),
                p.regions(), p.workTypes(), p.slots().stream()
                .map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList(),
                new Period(p.term(), p.start(), p.flexibleStart(), p.end()), p.minimumPay(), p.career(),
                p.duties(), p.adjustments());
    }
}
