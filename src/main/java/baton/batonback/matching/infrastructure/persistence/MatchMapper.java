package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 매칭 변경에 필요한 값만 복원하고 새 조건 사본은 JSON으로 저장한다. */
@Component
@RequiredArgsConstructor
class MatchMapper {

    private final JsonMapper json;

    /** 지난 회차의 모든 응답과 조건을 읽지 않는다. */
    MatchCase read(MatchCaseJpaEntity row, int lastRound) {
        return new MatchCase(row.id, row.jobRequestId, row.ownerId, row.instructorId,
                row.matchNo, row.state, lastRound, row.createdAt);
    }

    /** 재추천될 때 첫 추천의 번호와 생성 시각을 보존한다. */
    void reopen(MatchCaseJpaEntity row, Recommendation next, UUID operator) {
        row.state = next.match().state();
        row.updatedAt = next.round().window().sentAt();
        row.source = operator == null ? "SERVER" : "OPERATOR";
        row.createdBy = operator;
        row.closeReason = null;
        row.closedAt = null;
    }

    /** 이전 회차의 의사와 시각을 새 응답에 복사하지 않는다. */
    MatchRoundJpaEntity round(Recommendation next) {
        var row = new MatchRoundJpaEntity();
        var round = next.round();
        row.id = round.id();
        row.caseId = next.match().id();
        row.roundNo = round.sequence();
        row.kind = "RECOMMEND";
        row.sentAt = round.window().sentAt();
        row.expiresAt = round.window().expiresAt();
        row.jobVersion = round.jobVersion();
        row.instructorVersion = round.instructorVersion();
        row.snapshot = json.writeValueAsString(round.snapshot());
        row.matchGrade = round.grade();
        return row;
    }

    /** 마지막 회차의 두 응답은 업무 판단에만 쓰며 외부 응답으로 넘기지 않는다. */
    MatchCase.Current current(MatchCaseJpaEntity row, MatchRoundJpaEntity round) {
        return new MatchCase.Current(read(row, round.roundNo), round.id, round.sentAt, round.expiresAt,
                intent(round.ownerIntent), intent(round.instructorIntent), round.closedAt, hiring(row),
                "MATCHED".equals(round.outcome), row.closeReason);
    }

    /** 미응답은 그대로 비워 둔다. */
    private MatchCase.Intent intent(String value) {
        return value == null ? null : MatchCase.Intent.valueOf(value);
    }

    /** 직접 취소와 제외에 의한 취소를 같은 종료 상태로 기록한다. */
    void closeInterview(MatchCaseJpaEntity row, Instant now) {
        row.state = MatchCase.State.CLOSED;
        row.closeReason = "INTERVIEW_CANCELLED";
        row.closedAt = now;
        row.updatedAt = now;
    }

    /** 새로 제출한 사람의 응답과 시각만 바꾸며 만료로 기존 응답을 덮어쓰지 않는다. */
    void apply(MatchCaseJpaEntity row, MatchRoundJpaEntity round, MatchCase.Change change, Instant now) {
        if (row.ownerId.equals(change.actor())) {
            round.ownerIntent = change.intent().name();
            round.ownerIntentAt = change.at();
        } else if (row.instructorId.equals(change.actor())) {
            round.instructorIntent = change.intent().name();
            round.instructorIntentAt = change.at();
        }
        row.state = change.state();
        row.updatedAt = now;
        if (row.state == MatchCase.State.RESPONDING) return;
        // 면접 조율 단계의 취소가 이전 회차의 성사 기록을 덮어쓰지 않게 한다.
        if (change.action() == MatchCase.Action.CANCELLED) {
            closeInterview(row, change.at());
            return;
        }
        round.closedAt = change.at();
        if (row.state == MatchCase.State.INTERVIEWING) {
            round.outcome = "MATCHED";
        } else {
            round.outcome = "NOT_MATCHED";
            row.closeReason = round.outcome;
            row.closedAt = change.at();
        }
    }

    /** 마감 판단과 이의 검토에 필요한 현재 결과만 복원한다. */
    private Hiring hiring(MatchCaseJpaEntity row) {
        var outcome = row.hiringOutcome == null ? null : Hiring.Outcome.valueOf(row.hiringOutcome);
        return new Hiring(outcome, row.resultReportedBy, row.resultReportedAt, row.hiringConfirmDueAt,
                row.hiringConfirmedAt, row.hiringDisputedAt, row.hiringDisputeReviewedAt);
    }

    /** 미채용 또는 확정 채용만 매칭을 닫는다. 채용 보고 시점에는 닫지 않는다. */
    void writeHiring(MatchCaseJpaEntity row, Hiring hiring, Instant now) {
        row.hiringOutcome = hiring.outcome().name();
        row.resultReportedBy = hiring.reportedBy();
        row.resultReportedAt = hiring.reportedAt();
        row.hiringConfirmDueAt = hiring.dueAt();
        row.hiringConfirmedAt = hiring.confirmedAt();
        row.hiringDisputedAt = hiring.disputedAt();
        row.hiringDisputeReviewedAt = hiring.reviewedAt();
        row.updatedAt = now;
        if (hiring.outcome() == Hiring.Outcome.NOT_HIRED || hiring.confirmedAt() != null) {
            row.state = MatchCase.State.CLOSED;
            row.closeReason = row.hiringOutcome;
            row.closedAt = hiring.confirmedAt() == null ? now : hiring.confirmedAt();
        }
    }
}
