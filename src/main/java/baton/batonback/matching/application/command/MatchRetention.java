package baton.batonback.matching.application.command;

import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.port.MatchCleanup;
import baton.batonback.matching.application.port.MatchCleanup.Ended;
import baton.batonback.matching.domain.matchcase.Disclosure;
import baton.batonback.matching.domain.matchcase.MatchPrivacy;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.notification.api.ExpiredNotifications;
import baton.batonback.safety.api.ReportRetention;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 읽기 단계에서 차단한 연락처 공개를 종료하고, 종료된 면접의 상세 자료와 최소 이력을 순서대로 정리한다. */
@Service
@RequiredArgsConstructor
public class MatchRetention {

    private static final int LIMIT = 100;
    private final Clock clock;
    private final MatchCleanup cleanup;
    private final MatchRepository matches;
    private final DisclosureEndings endings;
    private final ReportRetention reports;
    private final RecommendationJobs jobs;
    private final ExpiredNotifications notifications;

    /** 처리한 행 수가 0이어도 보존 대상 뒤에 조회할 페이지가 남을 수 있다. */
    public record ResultPage(int changed, UUID next) {}

    /** 공개 만료는 작업 실행 시각이 아니라 실제 채용 확정 시각으로 계산한다. */
    @Transactional
    public int expire() {
        var now = clock.instant();
        var hiredBefore = now.minus(MatchPrivacy.CONTACT);
        var cases = cleanup.lockDisclosures(hiredBefore);
        for (var id : cases) {
            var current = matches.lockCurrent(id).orElseThrow();
            var until = current.hiring().confirmedAt().plus(MatchPrivacy.CONTACT);
            endings.end(current.match(), null, Disclosure.End.MATCH_CLOSED, until);
        }
        return cases.size() + cleanup.eraseConditions(now.minus(MatchPrivacy.CONDITIONS), hiredBefore);
    }

    /** 신고가 남은 매칭을 건너뛰어도 뒤 페이지의 기한 만료 건은 계속 처리한다. */
    @Transactional
    public ResultPage expireResults(UUID after) {
        var before = clock.instant().minus(MatchPrivacy.REPORT);
        var page = cleanup.lockEnded(before, after, LIMIT);
        if (page.isEmpty()) return new ResultPage(0, null);
        var held = reports.retainedCases(page.stream().map(Ended::id).toList());
        var available = page.stream().filter(row -> !held.contains(row.id())).toList();
        var past = available.stream().filter(row -> !row.currentExpired()).map(Ended::id).toList();
        int changed = past.isEmpty() ? 0 : cleanup.clearArchived(past, before);
        var eligible = available.stream().filter(Ended::currentExpired).toList();
        if (!eligible.isEmpty()) {
            var closed = jobs.closedJobs(eligible.stream().map(Ended::job).distinct().toList());
            var retired = eligible.stream().filter(row -> closed.contains(row.job())).map(Ended::id).toList();
            var ids = eligible.stream().map(Ended::id).toList();
            notifications.matches(ids);
            changed += cleanup.clearHistory(ids, retired);
        }
        return new ResultPage(changed, page.size() == LIMIT ? page.getLast().id() : null);
    }
}
