package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** 매칭의 채용 보고와 최종 확정을 구분한다. 현재 보고가 없으면 결과와 시각이 모두 비어 있다. */
public record Hiring(Outcome outcome, UUID reportedBy, Instant reportedAt, Instant dueAt,
        Instant confirmedAt, Instant disputedAt, Instant reviewedAt) {

    /** 강사 이의 또는 응답 불가능 상태이면 운영자 확인을 기다린다. */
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

    /** 채용 보고를 받은 강사만 제출할 수 있는 두 가지 응답이다. */
    public enum Answer { CONFIRM, DISPUTE }

    /** 확인, 무응답, 이의 접수, 운영자 최종 결정을 구분해 기록한다. */
    public enum Event { HIRING_CONFIRMED, HIRING_AUTO_CONFIRMED, HIRING_DISPUTED, HIRING_DISPUTE_RESOLVED }

    /** 운영자가 두 당사자에게 확인한 최종 결과와 근거다. */
    public record Resolution(Outcome outcome, String grounds) {

        /** 결론과 근거를 모두 받는다. */
        public Resolution {
            if ((outcome != Outcome.HIRED && outcome != Outcome.NOT_HIRED)
                    || grounds == null || grounds.isBlank() || grounds.length() > 1000) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
            grounds = grounds.strip();
        }

        /** 근거가 로그에 출력되지 않도록 한다. */
        @Override
        public String toString() {
            return "Resolution[" + outcome + "]";
        }
    }

    /** 기한 정각은 이미 답변할 수 없는 시각이다. 목록·상세·응답·정기 점검에 함께 쓴다. */
    public static boolean expired(Outcome outcome, Instant due, Instant confirmed, Instant disputed, Instant now) {
        return outcome == Outcome.HIRED && confirmed == null && disputed == null
                && due != null && !now.isBefore(due);
    }

    /** 실제로 보고한 채용만 자동 확정한다. 이의 처리 중이거나 검토가 끝난 건은 제외한다. */
    public boolean due(Instant now) {
        return reportedAt != null && reviewedAt == null && expired(outcome, dueAt, confirmedAt, disputedAt, now);
    }

    /** 기한 작업보다 이용 제한이 먼저 확정되면 기한이 지났어도 사람이 확인한다. */
    public boolean awaitingAnswer() {
        return outcome == Outcome.HIRED && reportedAt != null && confirmedAt == null
                && disputedAt == null && reviewedAt == null && dueAt != null;
    }

    /** 강사가 실제로 이의를 제기한 시각을 만들어 내지 않는다. */
    public Hiring requireReview() {
        if (!awaitingAnswer()) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        return new Hiring(Outcome.UNDER_REVIEW, reportedBy, reportedAt, dueAt, null, null, null);
    }

    /** 처리 지연이 채용 시각을 바꾸지 않도록 예정된 기한을 그대로 기록한다. */
    public Hiring expire(Instant now) {
        if (!due(now)) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        return confirm(dueAt);
    }

    /** 강사가 확인 기한 전에 답한 경우에만 수동 확정이나 이의 접수를 허용한다. */
    public Hiring respond(Answer answer, Instant now) {
        if (answer == null || outcome != Outcome.HIRED || reportedAt == null || confirmedAt != null
                || disputedAt != null || reviewedAt != null || dueAt == null || !now.isBefore(dueAt)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        if (answer == Answer.CONFIRM) return confirm(now);
        return new Hiring(Outcome.UNDER_REVIEW, reportedBy, reportedAt, dueAt, null, now, null);
    }

    /** 자동 확정과 강사 확인은 원장의 최초 보고 시각을 유지한다. */
    private Hiring confirm(Instant at) {
        return new Hiring(Outcome.HIRED, reportedBy, reportedAt, dueAt, at, null, null);
    }

    /** 운영자 확인 대기 건에 한해 최종 판단을 더한다. 공개 동의는 되살리지 않는다. */
    public Hiring resolve(Resolution resolution, Instant now) {
        if (outcome != Outcome.UNDER_REVIEW || reportedAt == null || reviewedAt != null || confirmedAt != null) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        var confirmed = resolution.outcome() == Outcome.HIRED ? now : null;
        return new Hiring(resolution.outcome(), reportedBy, reportedAt, dueAt, confirmed, disputedAt, now);
    }
}
