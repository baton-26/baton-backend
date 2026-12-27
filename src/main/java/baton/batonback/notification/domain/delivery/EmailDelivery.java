package baton.batonback.notification.domain.delivery;

import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 잠근 이메일 발송 한 건이다. 본문과 수신 주소는 보관하지 않는다. */
public record EmailDelivery(UUID id, UUID recipient, NotificationKind kind, UUID matchId, String eventKey,
        Instant createdAt, int attempts, Instant nextAttemptAt, Instant leaseUntil,
        State state, Failure lastFailure, boolean hasReceipt) {

    /** 시도 중인 건은 PENDING 상태에 처리 기한만 있고 다음 예약은 없다. */
    public enum State { PENDING, SKIPPED, SENT, FAILED }

    /** 오류 원문 대신 운영자가 조치 기준으로 사용할 수 있는 분류만 저장한다. */
    public enum Failure {
        SMTP_TEMPORARY, SMTP_REJECTED, RETRY_EXHAUSTED, ACCEPTANCE_UNKNOWN, UNCLASSIFIED;

        /** 이전 기록에 오류 원문이 있어도 알려진 코드만 외부로 전달한다. */
        public static Failure from(String code) {
            for (var failure : values()) {
                if (failure.name().equals(code)) return failure;
            }
            return UNCLASSIFIED;
        }
    }

    /** 한 번의 상태 변경으로 함께 저장하는 값들이다. */
    public record Change(State state, int attempts, Instant nextAttemptAt, Instant leaseUntil,
                         Instant sentAt, String error) {}

    /** 동일한 채널 기록을 다시 사용할 때 이전 작업의 뒤늦은 결과를 구별한다. */
    public record Claim(UUID id, int attempt, Instant until) {}

    /** 목록을 읽은 사이 이미 다른 작업자가 선점했거나 뒤로 미룬 건을 제외한다. */
    public boolean due(Instant now) {
        return state == State.PENDING && !hasReceipt && leaseUntil == null
                && nextAttemptAt != null && !now.isBefore(nextAttemptAt);
    }

    /** 전송을 시작한 작업이 결과를 남기지 못했다. 접수가 안 됐다고 가정하고 다시 보내면 안 된다. */
    public boolean abandoned(Instant now) {
        return state == State.PENDING && !hasReceipt && leaseUntil != null && !now.isBefore(leaseUntil);
    }

    /** 최초 가동 전 대기 건과 현재 발송 대상이 아닌 건은 다시 살리지 않는다. */
    public boolean excluded(Instant since) {
        return createdAt.isBefore(since) || EmailTopic.of(kind) == EmailTopic.IN_APP_ONLY;
    }

    /** 같은 실패를 두 번 눌러도 대기 중인 수동 예약을 변경하거나 감사 기록을 추가하지 않는다. */
    public boolean alreadyRequested(int expectedAttempts) {
        return state == State.PENDING && manualRetry() && attempts == expectedAttempts
                && nextAttemptAt != null && leaseUntil == null && !hasReceipt;
    }

    /** 실제 시도할 때만 횟수가 증가하므로 이전 실패를 보고 한 요청은 새 실패에 적용할 수 없다. */
    public void requireRetryable(int expectedAttempts, Instant since) {
        if (state != State.FAILED || lastFailure != Failure.RETRY_EXHAUSTED || hasReceipt
                || leaseUntil != null || nextAttemptAt != null || attempts < 1 || attempts != expectedAttempts
                || excluded(since)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 운영자가 허용한 한 번의 추가 시도를 구별하도록 직전 한도 소진 코드를 결과가 나올 때까지 보존한다. */
    public boolean manualRetry() {
        return lastFailure == Failure.RETRY_EXHAUSTED;
    }

    /** 발송이 가능한 시간대까지 미룰 때는 실제 시도 횟수를 늘리지 않는다. */
    public Change defer(Instant next) {
        return new Change(State.PENDING, attempts, next, null, null, manualRetry() ? lastFailure.name() : null);
    }

    /** 수신 거절이나 업무 종료는 전송 실패와 구분한다. */
    public Change skip() {
        return new Change(State.SKIPPED, attempts, null, null, null, null);
    }

    /** SMTP에 연결하기 전에 이번 시도 번호와 처리 기한을 함께 남긴다. */
    public Change start(Instant until) {
        return new Change(State.PENDING, attempts + 1, null, until, null, manualRetry() ? lastFailure.name() : null);
    }

    /** 처리 기한이 지난 작업자는 새 처리 결과에 덮어쓸 수 없다. */
    public boolean owns(Claim claim, Instant now) {
        return state == State.PENDING && !hasReceipt && id.equals(claim.id()) && attempts == claim.attempt() && leaseUntil != null
                && leaseUntil.equals(claim.until()) && now.isBefore(leaseUntil);
    }

    /** 발송사가 접수를 확인한 시각만 성공 시각으로 남긴다. */
    public Change accepted(Instant now) {
        return new Change(State.SENT, attempts, null, null, now, null);
    }

    /** 일시적 미접수에만 다음 예약을 남기고 이번 작업의 선점을 해제한다. */
    public Change retry(Instant next) {
        return new Change(State.PENDING, attempts, next, null, null, Failure.SMTP_TEMPORARY.name());
    }

    /** 영구 거부·한도 소진·결과 불명은 자동 발송 대기에서 제외한다. */
    public Change fail(Failure failure) {
        return new Change(State.FAILED, attempts, null, null, null, failure.name());
    }
}
