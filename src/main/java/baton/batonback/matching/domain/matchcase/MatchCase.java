package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.ResponseWindow;
import java.time.Instant;
import java.util.UUID;

/** 공고와 강사 한 쌍의 매칭이다. 새 회차를 열거나 제외로 닫는 상태 변경을 한 곳에서 판단한다. */
public record MatchCase(UUID id, UUID jobId, UUID owner, UUID instructor, int number, State state,
        int lastRound, Instant createdAt) {

    /** 면접 의사 확인부터 종료까지의 상태다. */
    public enum State { RESPONDING, INTERVIEWING, CLOSED }

    /** 새 회차에서만 쓰는 전송 정보다. 이전 회차의 사본과 응답은 변경하지 않는다. */
    public record Round(UUID id, int sequence, int jobVersion, int instructorVersion,
            AnonymousSnapshot snapshot, Grade grade, ResponseWindow window) {}

    /** 한 번에 저장할 매칭과 신규 회차다. */
    public record Recommendation(MatchCase match, Round round) {}

    /** 처음 추천하는 조합에는 새 매칭 ID와 익명 번호를 부여한다. */
    public static MatchCase begin(UUID job, UUID owner, UUID instructor, int number, Instant now) {
        return new MatchCase(UUID.randomUUID(), job, owner, instructor, number, State.RESPONDING, 0, now);
    }

    /** 신규 또는 재추천 가능한 종료 건만 응답 대기로 전환한다. */
    public Recommendation recommend(int jobVersion, int instructorVersion, AnonymousSnapshot snapshot,
            Grade grade, ResponseWindow window) {
        if (lastRound > 0 && state != State.CLOSED) {
            throw new IllegalStateException("이미 진행 중인 매칭입니다.");
        }
        var next = new MatchCase(id, jobId, owner, instructor, number, State.RESPONDING, lastRound + 1, createdAt);
        return new Recommendation(next, new Round(UUID.randomUUID(), next.lastRound(), jobVersion,
                instructorVersion, snapshot, grade, window));
    }

    /** 학원 제외는 응답 중인 추천을 즉시 닫고 당사자에게 일반 종료로만 표시한다. */
    public MatchCase closeExcluded() {
        if (state != State.RESPONDING) throw new IllegalStateException("응답 중인 매칭만 닫을 수 있습니다.");
        return new MatchCase(id, jobId, owner, instructor, number, State.CLOSED, lastRound, createdAt);
    }
}
