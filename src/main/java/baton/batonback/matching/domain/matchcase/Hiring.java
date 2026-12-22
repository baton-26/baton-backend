package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** 매칭의 채용 보고와 최종 확정을 구분한다. 현재 보고가 없으면 결과와 시각이 모두 비어 있다. */
public record Hiring(Outcome outcome, UUID reportedBy, Instant reportedAt, Instant dueAt,
        Instant confirmedAt, Instant disputedAt, Instant reviewedAt) {

    /** 운영자 확인 중인 값은 강사의 이의 제기로만 설정한다. */
    public enum Outcome { HIRED, NOT_HIRED, UNDECIDED, UNDER_REVIEW }

    /** 모집 종료를 선택한 요청에만 공고 버전이 필요하다. 사유는 운영 이력에만 남긴다. */
    public record Report(Outcome outcome, boolean closeJob, Long jobVersion, String reason) {

        /** 원장이 선택할 수 없는 상태와 모집 종료 조합을 차단한다. */
        public Report {
            if (outcome == null || outcome == Outcome.UNDER_REVIEW || (closeJob && outcome != Outcome.HIRED)
                    || closeJob != (jobVersion != null) || (jobVersion != null && jobVersion < 0)
                    || (reason != null && (reason.isBlank() || reason.length() > 500))) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
            if (reason != null) reason = reason.strip();
        }

        /** 사유를 일반 로그에 쓰지 않는다. */
        @Override
        public String toString() {
            return "Report[" + outcome + "]";
        }
    }

    /** 최초 입력 또는 결정 전에서 최종 선택으로 넘어갈 때만 새 보고를 만든다. */
    Hiring report(Report input, UUID actor, Instant now, Duration period) {
        if (outcome != null && (outcome != Outcome.UNDECIDED || input.outcome() == Outcome.UNDECIDED)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        if ((outcome == Outcome.UNDECIDED) != (input.reason() != null)) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        var deadline = input.outcome() == Outcome.HIRED ? now.plus(period) : null;
        return new Hiring(input.outcome(), actor, now, deadline, null, null, null);
    }

    /** 결정 전으로 기록한 시각을 기준으로 안내하며 최초 면접 시각은 사용하지 않는다. */
    public boolean reminderDue(Instant now, Duration delay) {
        return outcome == Outcome.UNDECIDED && reportedAt != null && !now.isBefore(reportedAt.plus(delay));
    }
}
