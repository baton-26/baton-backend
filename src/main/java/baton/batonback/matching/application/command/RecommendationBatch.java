package baton.batonback.matching.application.command;

import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.query.CandidateSelection;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import java.time.Clock;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 공고별 자리를 계산해 가장 적합한 후보만 저장한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RecommendationBatch {

    private static final int PAGE = 100;
    private static final Comparator<RankedCandidate> ORDER = Comparator.comparing(RankedCandidate::rank);

    private final RecommendationJobs jobs;
    private final CandidateSelection selection;
    private final MatchRepository matches;
    private final RecommendOne writer;
    private final Clock clock;

    @Value("${baton.matching.capacity:5}")
    private int capacity;

    /** 여러 서버에서 정기 작업이 겹치면 한 곳만 전체 공고를 순회한다. */
    @Transactional
    public int sweep() {
        if (!matches.tryStartSweep()) return 0;
        int total = 0;
        UUID cursor = null;
        while (true) {
            var ids = jobs.openAfter(cursor, clock.instant(), PAGE);
            for (UUID id : ids) {
                try {
                    total += fill(id);
                } catch (RuntimeException failed) {
                    // 한 공고의 실패가 다음 공고의 추천을 막거나 개인정보를 로그에 남기지 않게 한다.
                    log.warn("추천 대조 실패. 다음 주기에 다시 확인합니다. 유형={}", failed.getClass().getSimpleName());
                }
            }
            if (ids.size() < PAGE) return total;
            cursor = ids.getLast();
        }
    }

    /** 페이지별 상위 순위가 아닌 전체 후보의 상위 순위를 구한다. 필요한 자리 수만큼만 보관한다. */
    public int fill(UUID job) {
        long vacant = capacity - matches.occupied(job);
        if (vacant <= 0) return 0;
        var best = new PriorityQueue<>(ORDER.reversed());
        UUID cursor = null;
        do {
            var page = selection.page(job, cursor, PAGE);
            for (var candidate : page.candidates()) {
                best.add(RankedCandidate.of(candidate));
                if (best.size() > vacant) best.remove();
            }
            cursor = page.next();
        } while (cursor != null);

        int created = 0;
        for (var candidate : best.stream().sorted(ORDER).toList()) {
            if (writer.save(candidate.candidate(), capacity)) created++;
        }
        return created;
    }
}
