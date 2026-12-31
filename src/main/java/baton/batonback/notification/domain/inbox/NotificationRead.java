package baton.batonback.notification.domain.inbox;

import java.time.Instant;
import java.util.UUID;

/** 읽음 결과에는 관련 화면에 필요한 정보만 포함한다. 이동 정보는 열람 권한을 부여하지 않는다. */
public record NotificationRead(UUID id, Instant readAt, Destination destination) {

    /** 클라이언트가 웹 경로나 앱 화면으로 변환할 수 있는 목적지의 전체 목록이다. */
    public enum Screen {
        RECOMMENDATION, RECOMMENDATIONS, INTERVIEW, INTERVIEWS, DISCLOSURE, HIRING_RESULT,
        JOB_MANAGEMENT, JOB_NOTICES, MATCH_NOTICES, ACADEMY_VERIFICATIONS, PROFILE, ACCOUNT, ACCOUNT_PROTECTION
    }

    /** 상세 화면은 해당 자원 ID를, 공통 화면은 null을 사용한다. */
    public record Destination(Screen screen, UUID resourceId) {

        /** 관련 ID가 없는 알림에 불완전한 상세 경로를 만들지 않는다. */
        private static Destination detail(Screen screen, UUID resourceId) {
            return resourceId == null ? null : new Destination(screen, resourceId);
        }
    }

    /** 알림 종류와 일치하는 식별자만 선택한다. 내부 신고 ID나 사용자 입력 URL은 받지 않는다. */
    public static NotificationRead of(UUID id, Instant readAt, NotificationKind kind, UUID caseId,
                                      UUID jobId, UUID verificationId) {
        Destination destination = switch (kind) {
            case NEW_MATCH, RECONFIRM_REQUEST, RESPONSE_DUE_SOON ->
                    Destination.detail(Screen.RECOMMENDATION, caseId);
            case MATCH_ENDED, CONDITION_ENDED -> new Destination(Screen.RECOMMENDATIONS, null);
            case MATCHED, SLOT_SELECT_REQUEST, SLOT_REPROPOSE_REQUEST, SLOT_SELECTED, OTHER_SLOTS_REQUESTED,
                 INTERVIEW_RESCHEDULED, CONDITION_CHANGE_NOTICE -> Destination.detail(Screen.INTERVIEW, caseId);
            case INTERVIEW_CONFIRMED, DISCLOSURE_READY, INTERVIEW_PLACE_CHANGED ->
                    Destination.detail(Screen.DISCLOSURE, caseId);
            case INTERVIEW_CANCELLED, INTERVIEW_CONDITION_CANCELLED, INTERVIEW_NOT_HELD ->
                    new Destination(Screen.INTERVIEWS, null);
            case RESULT_RECORD_REQUEST, NOT_HIRED, HIRING_CONFIRM_REQUEST, HIRING_CONFIRMED, HIRING_DISPUTED,
                 HIRING_DISPUTE_RESOLVED, HIRING_REVIEW_REQUIRED, HIRING_REVIEW_RESOLVED ->
                    Destination.detail(Screen.HIRING_RESULT, caseId);
            case OPERATOR_NOTICE -> jobId == null ? Destination.detail(Screen.MATCH_NOTICES, caseId)
                    : Destination.detail(Screen.JOB_NOTICES, jobId);
            case JOB_AUTO_PAUSED -> Destination.detail(Screen.JOB_MANAGEMENT, jobId);
            case VERIFICATION_RESULT -> Destination.detail(Screen.ACADEMY_VERIFICATIONS, verificationId);
            case REPORT_RESOLVED -> new Destination(Screen.ACCOUNT_PROTECTION, null);
            case PROFILE_CHECK -> new Destination(Screen.PROFILE, null);
            case ACCOUNT_NOTICE, ACCOUNT_WARNING, ACCOUNT_SUSPENDED, SUSPENSION_REVOKED ->
                    new Destination(Screen.ACCOUNT, null);
            case PRIVACY_CLEANUP_FAILED, SERVICE_NOTICE -> null;
        };
        return new NotificationRead(id, readAt, destination);
    }
}
