package baton.batonback.matching.application.query;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.job.api.OperatorJobs;
import baton.batonback.matching.application.query.OperatorMatchViews.Filter;
import baton.batonback.matching.application.query.OperatorMatchViews.Row;
import baton.batonback.matching.application.query.OperatorMatchViews.Stage;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Slot;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 매칭과 현재 일정으로 운영자의 다음 행동을 안내한다. 실제 저장은 기존 대리 기록 API가 검증한다. */
@Service
@RequiredArgsConstructor
public class OperatorMatchQuery {

    private static final Duration DELAY = WorkType.SCHEDULE_DELAYED.threshold();
    private final OperatorMatchViews matches;
    private final InterviewViews interviews;
    private final OperatorJobs jobs;
    private final OperatorHistory history;
    private final AuditTrail audit;
    private final Clock clock;

    /** 공고 UUID와 표시 번호를 함께 주면 두 조건이 모두 맞아야 한다. */
    public record Search(UUID jobRequestId, Integer publicNo, Integer matchNo, Stage stage, Boolean delayed,
            Boolean past, UUID cursor) {}

    /** 운영 화면에서 입력을 열거나 닫는 근거다. */
    public enum Recording { NOT_CONFIRMED, BEFORE_END, ATTENDANCE, HIRING, FINAL_DECISION, REPORTED, UNDER_REVIEW, CLOSED }

    /** 현재 회차에 두 사람이 모두 확인한 경우에만 확정 후보 번호를 제공한다. */
    public record Summary(UUID id, UUID jobRequestId, int publicNo, int matchNo, int roundNo, Stage stage,
            Integer scheduleVersion, UUID slotId, Instant startAt, Instant endAt, String heldStatus,
            String hiringOutcome, Instant waitingSince, boolean delayed, boolean past,
            boolean canRecordAttendance, boolean canReportHiring, Recording recording) {}

    /** 운영자 상세에는 현재 회차의 후보 시간과 운영자용 진행 이력을 함께 담는다. */
    public record Detail(Summary summary, List<Slot> slots, List<OperatorHistory.Event> history) {}

    /** 공고 번호를 먼저 해석하고 목록에 필요한 공고 번호를 한꺼번에 받는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Slice<Summary> list(CurrentUser user, Search search, int size) {
        user.require("OPERATOR");
        int limit = Slice.limit(size);
        if ((search.publicNo() != null && search.publicNo() < 1)
                || (search.matchNo() != null && (search.matchNo() < 100000 || search.matchNo() > 999999))) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        UUID job = search.jobRequestId();
        if (search.publicNo() != null) {
            var found = jobs.idOf(search.publicNo());
            if (found.isEmpty() || (job != null && !found.get().equals(job))) return new Slice<>(List.of(), null);
            job = found.get();
        }
        var now = clock.instant();
        var rows = matches.find(new Filter(null, job, search.matchNo(), search.stage(), search.delayed(),
                search.past(), search.cursor(), now, now.minus(DELAY)), limit);
        var numbers = jobs.publicNumbers(rows.stream().map(Row::jobId).distinct().toList());
        return Slice.from(rows.stream().map(row -> summary(row, numbers.get(row.jobId()))).toList(), size, Summary::id);
    }

    /** 상세를 열어도 일정 지연 기준이나 상담 이력을 변경하지 않는다. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Detail detail(CurrentUser user, UUID id) {
        var actor = user.require("OPERATOR");
        var now = clock.instant();
        var row = matches.find(new Filter(id, null, null, null, null, null, null, now, now.minus(DELAY)), 1)
                .stream().findFirst().orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var number = jobs.publicNumbers(List.of(row.jobId())).get(row.jobId());
        var summary = summary(row, number);
        List<Slot> slots = summary.stage() == Stage.SCHEDULING
                ? interviews.slots(List.of(id)).getOrDefault(id, List.of()) : List.of();
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.MATCH_CASE, id, AuditTrail.Action.VIEW_PRIVATE,
                AuditTrail.Purpose.MATCH_MANAGEMENT, AuditTrail.Result.SUCCESS));
        return new Detail(summary, slots, history.recent(new Target(null, id), 50));
    }

    /** 목록과 상세에 동일한 회차 번호와 가능 여부를 제공한다. */
    private Summary summary(Row row, int number) {
        var stage = Stage.valueOf(row.stage());
        var action = recording(stage, row);
        return new Summary(row.id(), row.jobId(), number, row.matchNo(), row.roundNo(), stage, row.scheduleVersion(),
                row.slotId(), row.startAt(), row.endAt(), row.heldStatus(), row.outcome(), row.waitingSince(),
                row.delayed(), row.past(), action == Recording.ATTENDANCE,
                action == Recording.HIRING || action == Recording.FINAL_DECISION, action);
    }

    /** 채용 이의와 이미 보고한 결과를 일반 대리 입력으로 덮지 않게 한다. */
    private Recording recording(Stage stage, Row row) {
        if (stage == Stage.CLOSED) return Recording.CLOSED;
        if (row.slotId() == null) return Recording.NOT_CONFIRMED;
        if (stage == Stage.CONFIRMED) return row.past() ? Recording.ATTENDANCE : Recording.BEFORE_END;
        if (stage != Stage.HIRING) return Recording.NOT_CONFIRMED;
        return switch (row.outcome()) {
            case null -> Recording.HIRING;
            case "UNDECIDED" -> Recording.FINAL_DECISION;
            case "UNDER_REVIEW" -> Recording.UNDER_REVIEW;
            default -> Recording.REPORTED;
        };
    }
}
