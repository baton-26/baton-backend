package baton.batonback.matching.application.query;

import baton.batonback.academy.api.RecruitingApprovals;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.job.api.OperatorJobs;
import baton.batonback.job.api.OperatorJobs.Row;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.query.JobActivity.Counts;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 한 조회 시점에서 모집 공고와 학원 승인, 추천 진행 수를 합친다. */
@Service
@RequiredArgsConstructor
public class OperatorJobQuery {

    private static final int BATCH = 100;
    private static final Counts NEVER_MATCHED = new Counts(0, 0, null);
    private final OperatorJobs jobs;
    private final RecommendationJobs conditions;
    private final RecruitingApprovals approvals;
    private final JobActivity activity;
    private final OperatorHistory history;
    private final AuditTrail audit;
    private final Clock clock;

    /** 학원 검수 보류를 진행 건수와 별도로 구분한다. */
    public enum Status { WAITING, IN_PROGRESS, ON_HOLD }

    /** 상태와 진행 수만으로 조건에 맞는 후보가 있는지 단정할 수 없다. */
    public record Summary(UUID id, int publicNo, String workRegionId, String workType, String payUnit,
            long payMin, long payMax, List<String> subjects, List<String> grades, Instant closesAt,
            Status status, long activeCount, long totalCount, Instant waitingSince) {}

    /** 학원 ID와 자유 입력 문구를 제외한 조건과 상태 이력이다. */
    public record Detail(Summary summary, int conditionVersion, List<RecommendationJobs.Slot> slots,
            String termType, LocalDate startOn, boolean startNegotiable, LocalDate endOn, int minCareerMonths,
            List<String> extraDuties, Map<String, String> adjustments, List<OperatorHistory.Event> history) {}

    /** 필터를 통과한 항목을 한 건 더 찾을 때까지 공고를 묶음 단위로 읽는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Slice<Summary> list(CurrentUser user, Status status, Integer publicNo, UUID cursor, int size) {
        user.require("OPERATOR");
        if (publicNo != null && publicNo < 1) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        int limit = Slice.limit(size);
        Instant now = clock.instant();
        var result = new ArrayList<Summary>();
        int batch = status == null ? limit : BATCH;
        while (result.size() < limit) {
            var rows = jobs.open(publicNo, cursor, now, batch);
            for (var summary : summarize(rows)) {
                if (status == null || status == summary.status()) result.add(summary);
            }
            if (rows.size() < batch || publicNo != null) break;
            cursor = rows.getLast().id();
        }
        return Slice.from(result, size, Summary::id);
    }

    /** 전체 업무 집계가 공고 목록과 같은 승인·마감·추천 기준을 사용하게 한다. */
    List<Summary> openBatch(UUID after, Instant now, int limit) {
        return summarize(jobs.open(null, after, now, limit));
    }

    /** 운영자의 상세 열람만 감사하고 추천을 만들거나 공고를 수정하지 않는다. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Detail detail(CurrentUser user, UUID id) {
        var actor = user.require("OPERATOR");
        var now = clock.instant();
        var row = jobs.findOpen(id, now).orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var job = conditions.findOpen(id, now)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var summary = summarize(List.of(row)).getFirst();
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.JOB_REQUEST, id, AuditTrail.Action.VIEW_PRIVATE,
                AuditTrail.Purpose.MATCH_MANAGEMENT, AuditTrail.Result.SUCCESS));
        return new Detail(summary, job.version(), job.slots(), job.term(), job.start(), job.flexibleStart(),
                job.end(), job.career(), job.duties(), job.adjustments(), recent(id));
    }

    /** 두 모듈이 제공한 최근 이력을 작성 시각 순으로 합치고 최대 50건만 반환한다. */
    private List<OperatorHistory.Event> recent(UUID jobId) {
        var events = new ArrayList<>(history.recent(new Target(jobId, null), 50));
        for (var event : jobs.history(jobId, 50)) {
            events.add(new OperatorHistory.Event(event.type(), event.occurredAt(), null));
        }
        return events.stream().sorted(Comparator.comparing(OperatorHistory.Event::occurredAt).reversed())
                .limit(50).toList();
    }

    /** 공고별 반복 조회 없이 학원과 매칭을 각각 한 번씩 읽는다. */
    private List<Summary> summarize(List<Row> rows) {
        var approved = approvals.approvedSince(rows.stream().map(Row::academyId).distinct().toList());
        var counts = activity.byJob(rows.stream().map(Row::id).toList());
        return rows.stream().map(row -> summary(row, approved.get(row.academyId()),
                counts.getOrDefault(row.id(), NEVER_MATCHED))).toList();
    }

    /** 모집과 승인이 모두 유효하고 마지막 자리까지 비워진 시각부터 대기로 본다. */
    private Summary summary(Row row, Instant approved, Counts counts) {
        Status status = Status.ON_HOLD;
        Instant since = null;
        if (approved != null) {
            status = counts.active() > 0 ? Status.IN_PROGRESS : Status.WAITING;
            if (status == Status.WAITING) {
                since = approved.isAfter(row.openedAt()) ? approved : row.openedAt();
                var released = counts.lastReleasedAt();
                if (released != null && released.isAfter(since)) since = released;
            }
        }
        return new Summary(row.id(), row.publicNo(), row.workRegionId(), row.workType(), row.payUnit(), row.payMin(),
                row.payMax(), row.subjects(), row.grades(), row.closesAt(), status, counts.active(), counts.total(), since);
    }
}
