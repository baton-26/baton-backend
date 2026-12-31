package baton.batonback.safety.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** 담당자 한 명이 접수한 신고를 검토하고 근거와 함께 한 번만 결정한다. */
public record Review(AbuseReport report, Status status, long version, UUID handler, Decision decision,
        Instant resolvedAt) {

    /** 접수, 검토, 완료 순서로만 진행한다. */
    public enum Status { NEW, REVIEWING, RESOLVED }

    /** 신고 원문과 정지 해제 사유는 각각 종결·해제 시점부터 같은 기간 보관한다. */
    public static final Duration CONTENT_RETENTION = Duration.ofDays(30);

    /** 일일 정리가 아직 실행되지 않았어도 원문 열람 기한을 연장하지 않는다. */
    public static boolean contentExpired(Instant endedAt, Instant now) {
        return endedAt != null && !endedAt.plus(CONTENT_RETENTION).isAfter(now);
    }

    /** 경고와 이용 정지만 제재 이력을 만든다. */
    public enum Action {
        NONE, NOTICE, WARNING, SUSPEND_7, SUSPEND_30, SUSPEND_INDEFINITE;

        /** 주의 안내에는 이용 제한과 제재 기록이 없다. */
        public boolean sanction() {
            return this != NONE && this != NOTICE;
        }

        /** 정해진 기간이 없는 정지는 해제 전까지 계속된다. */
        public Instant expires(Instant start) {
            return switch (this) {
                case SUSPEND_7 -> start.plus(Duration.ofDays(7));
                case SUSPEND_30 -> start.plus(Duration.ofDays(30));
                default -> null;
            };
        }
    }

    /** 신고자에게 전할 답변과 내부 판단 근거를 분리한다. */
    public record Decision(Action action, String resolution, String reporterReply, String internalNote) {

        /** 공개 답변과 처리 근거는 필수이며 내부 메모만 생략할 수 있다. */
        public Decision {
            if (action == null) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            resolution = required(resolution);
            reporterReply = required(reporterReply);
            if (internalNote != null) internalNote = required(internalNote);
        }

        /** 로그에 신고 원문이나 내부 기록을 남기지 않는다. */
        @Override
        public String toString() {
            return "Decision[" + action + "]";
        }
    }

    /** 판단 근거와 해제 사유 모두 동일한 저장 한도를 적용한다. */
    static String required(String text) {
        if (text == null || text.isBlank() || text.length() > 2000) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        return text.strip();
    }

    /** 다른 운영자가 먼저 처리했거나 오래된 화면이면 기존 결정을 보존한다. */
    private void expect(long seen, Status expected) {
        if (seen != version || status != expected) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
    }

    /** 검토를 시작할 때 담당자를 배정한다. */
    public Review start(UUID operator, long seen) {
        expect(seen, Status.NEW);
        return new Review(report, Status.REVIEWING, version + 1, operator, null, null);
    }

    /** 검토를 담당한 운영자만 최종 조치와 답변을 확정한다. */
    public Review decide(UUID operator, long seen, Decision decision, Instant now) {
        expect(seen, Status.REVIEWING);
        if (!operator.equals(handler)) throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        return new Review(report, Status.RESOLVED, version + 1, operator, decision, now);
    }
}
