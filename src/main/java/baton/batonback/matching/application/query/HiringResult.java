package baton.batonback.matching.application.query;

import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.matching.domain.matchcase.MatchCase;
import java.time.Instant;
import java.util.UUID;

/** 당사자에게 보여 줄 채용 결과다. 상대 신원, 기록자와 운영 사유는 포함하지 않는다. */
public record HiringResult(UUID id, UUID roundId, int matchNo, Status status, Instant confirmDueAt, Instant confirmedAt,
        String message) {

    /** 면접 진행, 원장의 채용 보고, 강사의 확인과 운영자 검토를 구분한다. */
    public enum Status { PENDING, UNDECIDED, AWAITING_CONFIRMATION, UNDER_REVIEW, HIRED, NOT_HIRED }

    /** 저장 직후에도 조회와 동일한 표시 규칙을 사용한다. */
    public static HiringResult of(MatchCase.Current current, Hiring hiring, Instant now) {
        var match = current.match();
        return of(match.id(), current.roundId(), match.number(), hiring.outcome(), hiring.dueAt(), hiring.confirmedAt(),
                hiring.disputedAt(), now);
    }

    /** 서비스 알림으로 들어왔을 때 표시할 확인 기한과 무응답 안내를 함께 제공한다. */
    static HiringResult of(UUID id, UUID roundId, int number, Hiring.Outcome outcome, Instant due, Instant confirmed,
            Instant disputed, Instant now) {
        // 정기 작업이 늦더라도 기한을 넘긴 채용 보고를 확인 대기로 표시하지 않는다.
        if (Hiring.expired(outcome, due, confirmed, disputed, now)) confirmed = due;
        Status status = switch (outcome) {
            case null -> Status.PENDING;
            case UNDECIDED -> Status.UNDECIDED;
            case UNDER_REVIEW -> Status.UNDER_REVIEW;
            case NOT_HIRED -> Status.NOT_HIRED;
            case HIRED -> confirmed == null ? Status.AWAITING_CONFIRMATION : Status.HIRED;
        };
        String message = switch (status) {
            case AWAITING_CONFIRMATION -> "강사가 기한까지 답하지 않으면 채용으로 확정돼요.";
            case PENDING, UNDECIDED -> "면접을 마쳤어요. 채용 결과를 기다리고 있어요.";
            case UNDER_REVIEW -> "운영자가 채용 여부를 확인하고 있어요.";
            case HIRED -> "채용이 확정됐어요.";
            case NOT_HIRED -> "미채용으로 종료됐어요.";
        };
        return new HiringResult(id, roundId, number, status, status == Status.AWAITING_CONFIRMATION ? due : null,
                confirmed, message);
    }
}
