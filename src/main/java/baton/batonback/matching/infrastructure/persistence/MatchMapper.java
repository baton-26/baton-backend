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

    /** 대기는 이미 무응답 기한이 지났다면 그 기한부터 계산한다. */
    void close(MatchCase closed, MatchCaseJpaEntity row, MatchRoundJpaEntity round, Instant now) {
        Instant ended = now.isBefore(round.expiresAt) ? now : round.expiresAt;
        row.state = closed.state();
        row.closeReason = "NOT_MATCHED";
        row.updatedAt = now;
        row.closedAt = ended;
        round.outcome = "NOT_MATCHED";
        round.closedAt = ended;
    }
}
