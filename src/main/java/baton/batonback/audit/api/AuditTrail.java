package baton.batonback.audit.api;

import java.util.Objects;
import java.util.UUID;

/** 민감 정보 접근 또는 업무 처리 사실을 현재 업무 트랜잭션에 남긴다. */
public interface AuditTrail {

    /** 호출한 모듈은 대상의 원문이나 메모를 전달할 수 없다. */
    void record(Event event);

    /** 어떤 종류의 대상을 다루었는지 구분한다. */
    enum Target { ACCOUNT_SANCTION, ABUSE_REPORT, ACCOUNT_BLOCK, VERIFICATION_CASE, ACADEMY, ACCOUNT, INTERVIEW,
        DISCLOSURE_CONSENT, NOTIFICATION_DELIVERY, JOB_REQUEST, MATCH_CASE }

    /** 업무 화면의 행동을 코드로만 받는다. */
    enum Action { WITHDRAW, START_REVIEW, RESOLVE_REPORT, REVOKE_SUSPENSION, SUBMIT_REPORT, BLOCK, UNBLOCK, VIEW_PRIVATE, REVIEW, ASSIGN, RESCHEDULE, CANCEL, AGREE, END_CONSENT, DISCLOSURE_READY, CHANGE_VENUE,
        RECORD_ATTENDANCE, REPORT_HIRING, CONFIRM_HIRING, DISPUTE_HIRING, RESOLVE_HIRING, REQUEST_EMAIL_RETRY,
        SEND_OPERATOR_NOTICE, ADD_INTERNAL_MEMO, RECOMMEND }

    /** 사용자 입력 문구가 감사 기록에 섞이지 않도록 목적을 제한한다. */
    enum Purpose { MEMBER_SAFETY, ACADEMY_VERIFICATION, ACCOUNT_MANAGEMENT, INTERVIEW_SCHEDULING, INTERVIEW_DISCLOSURE,
        HIRING, NOTIFICATION_MANAGEMENT, MATCH_MANAGEMENT }

    /** 거부 내역은 호출한 트랜잭션이 커밋된 경우에만 남는다. */
    enum Result { SUCCESS, DENIED }

    /** 시스템 작업이면 행위자만 비어 있을 수 있다. */
    record Event(UUID actorId, Target target, UUID targetId, Action action, Purpose purpose, Result result) {

        /** 대상 없는 기록과 임의 텍스트를 받지 않는다. */
        public Event {
            Objects.requireNonNull(target);
            Objects.requireNonNull(targetId);
            Objects.requireNonNull(action);
            Objects.requireNonNull(purpose);
            Objects.requireNonNull(result);
        }
    }
}
