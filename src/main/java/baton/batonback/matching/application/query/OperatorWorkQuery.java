package baton.batonback.matching.application.query;

import baton.batonback.academy.api.PendingVerifications;
import baton.batonback.matching.application.query.OperatorMatchViews.Filter;
import baton.batonback.matching.application.query.OperatorMatchViews.Stage;
import baton.batonback.notification.api.FailedDeliveries;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.OpenReports;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 각 모듈이 공개한 최소 항목을 조합해 운영 홈의 한 시점 현황을 만든다. */
@Service
@RequiredArgsConstructor
public class OperatorWorkQuery {

    private static final int BATCH = 100;
    private final PendingVerifications verifications;
    private final OperatorJobQuery jobs;
    private final OperatorMatchViews matches;
    private final HiringViews hiring;
    private final OpenReports reports;
    private final FailedDeliveries emails;
    private final Clock clock;

    /** 업무를 처리하지 않고 검색 결과, 집계와 다음 커서를 함께 계산한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkPage list(CurrentUser user, WorkType type, Boolean urgent, String q, String cursor, int size) {
        user.require("OPERATOR");
        var now = clock.instant();
        var page = new WorkPage.Collector(now, urgent, q, cursor, size);
        for (var source : WorkType.values()) {
            if (type == null || type == source) collect(source, page, now);
        }
        return page.result();
    }

    /** 전용 목록과 같은 대기 기준을 적용한다. 검수 보류 공고는 추천 대기 건에서 제외한다. */
    private void collect(WorkType type, WorkPage.Collector page, Instant now) {
        switch (type) {
            case VERIFICATION -> scan(verifications::pendingVerifications, PendingVerifications.Verification::id,
                    row -> page.accept(type, row.id(), null, row.submittedAt()));
            case RECOMMENDATION_WAITING -> scan((after, limit) -> jobs.openBatch(after, now, limit),
                    OperatorJobQuery.Summary::id, row -> {
                        if (row.status() == OperatorJobQuery.Status.WAITING) {
                            page.accept(type, row.id(), Integer.toString(row.publicNo()), row.waitingSince());
                        }
                    });
            case SCHEDULE_DELAYED -> scan((after, limit) -> delayed(after, now, limit), OperatorMatchViews.Row::id,
                    row -> page.accept(type, row.id(), row.matchNo().toString(), row.waitingSince()));
            case HIRING_DISPUTE -> scan(hiring::pending, HiringViews.Dispute::id,
                    row -> page.accept(type, row.id(), Integer.toString(row.matchNo()), row.disputedAt()));
            case REPORT -> scan(reports::openReports, OpenReports.Report::id,
                    row -> page.accept(type, row.id(), row.reportNo(), row.createdAt()));
            case EMAIL_FAILURE -> scan(emails::failedDeliveries, FailedDeliveries.Delivery::id,
                    row -> page.accept(type, row.id(), null, row.failedAt(), row.errorCode()));
        }
    }

    /** 현재 회차의 마지막 조율 행동을 기준으로 이미 지연된 건만 찾는다. */
    private List<OperatorMatchViews.Row> delayed(UUID after, Instant now, int limit) {
        var cutoff = now.minus(WorkType.SCHEDULE_DELAYED.threshold());
        return matches.find(new Filter(null, null, null, Stage.SCHEDULING, true, null, after, now, cutoff), limit);
    }

    /** 화면 크기와 관계없이 각 원본의 마지막 행까지 읽어 건수 누락을 막는다. */
    private <T> void scan(BiFunction<UUID, Integer, List<T>> read, Function<T, UUID> id, Consumer<T> consume) {
        UUID after = null;
        while (true) {
            var rows = read.apply(after, BATCH);
            rows.forEach(consume);
            if (rows.size() < BATCH) return;
            after = id.apply(rows.getLast());
        }
    }
}
