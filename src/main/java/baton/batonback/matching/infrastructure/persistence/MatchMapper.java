package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import java.time.Instant;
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
    void reopen(MatchCaseJpaEntity row, Recommendation next) {
        row.state = next.match().state();
        row.updatedAt = next.round().window().sentAt();
        row.source = "SERVER";
        row.createdBy = null;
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
                intent(round.ownerIntent), intent(round.instructorIntent), round.closedAt, row.hiringOutcome,
                "MATCHED".equals(round.outcome), "HIRED".equals(row.closeReason) && row.hiringConfirmedAt != null);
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
}
