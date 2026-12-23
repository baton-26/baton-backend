package baton.batonback.matching.application.command;

import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.matching.application.query.Candidate;
import baton.batonback.matching.application.query.CandidateSelection;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.notification.api.MatchNotifications;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 한 건의 추천, 회차, 이력과 양쪽 알림을 독립된 한 트랜잭션으로 처리한다. */
@Service
@RequiredArgsConstructor
public class RecommendOne {

    private final RecommendationJobs jobs;
    private final RecommendationInstructors instructors;
    private final CandidateSelection selection;
    private final MatchRepository matches;
    private final MatchNotifications notifications;
    private final Clock clock;

    @Value("${baton.matching.response-period:PT48H}")
    private Duration period;

    /** 공고 공유 잠금 → 프로필 → 기존 매칭 순서로 잠근다. 다른 공고와 강사의 진행은 막지 않는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean save(Candidate candidate, int capacity) {
        var instructor = candidate.instructor().id();
        var job = candidate.job().id();
        if (!jobs.share(job) || !instructors.lock(instructor)) return false;
        var prior = matches.lock(job, instructor);
        var checked = selection.recheck(candidate).orElse(null);
        if (checked == null || matches.occupied(job) >= capacity) return false;

        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!now.isBefore(checked.job().closesAt())) return false;
        var window = ResponseWindow.start(now, checked.job().closesAt(), period);
        var snapshot = RankedCandidate.snapshot(checked);
        // 같은 조합은 프로필 잠금으로 직렬화된다. 새 번호가 다른 조합과 겹치면 번호만 다시 뽑는다.
        for (int attempt = 0; attempt < 5; attempt++) {
            var match = prior.orElseGet(() -> MatchCase.begin(job, checked.owner(), instructor,
                    ThreadLocalRandom.current().nextInt(100000, 1000000), now));
            var next = match.recommend(checked.job().version(), checked.instructor().version(), snapshot,
                    checked.comparison().grade().orElseThrow(), window);
            if (matches.save(next, prior.isEmpty())) {
                notifications.recommended(match.id(), next.round().id(), match.owner(), instructor, now, window.emailAt());
                return true;
            }
        }
        return false;
    }
}
