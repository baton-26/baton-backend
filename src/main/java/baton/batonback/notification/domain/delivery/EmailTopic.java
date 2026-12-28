package baton.batonback.notification.domain.delivery;

import baton.batonback.notification.domain.inbox.NotificationKind;

/** 알림함과 별도로 이메일까지 보낼 사건만 명시한다. 새 사건은 기본적으로 서비스 안에서만 보인다. */
public enum EmailTopic {
    RECOMMENDATION, INTERVIEW, REQUIRED, IN_APP_ONLY;

    /** 면접 후 채용 확인 요청까지 면접 수신 설정을 따르고, 이의 내용은 메일에 싣지 않는다. */
    public static EmailTopic of(NotificationKind kind) {
        return switch (kind) {
            case NEW_MATCH, RECONFIRM_REQUEST, RESPONSE_DUE_SOON -> RECOMMENDATION;
            case SLOT_SELECT_REQUEST, SLOT_REPROPOSE_REQUEST, SLOT_SELECTED, OTHER_SLOTS_REQUESTED,
                    INTERVIEW_CONFIRMED, INTERVIEW_RESCHEDULED, INTERVIEW_PLACE_CHANGED,
                    CONDITION_CHANGE_NOTICE, INTERVIEW_CANCELLED, INTERVIEW_CONDITION_CANCELLED,
                    HIRING_CONFIRM_REQUEST -> INTERVIEW;
            case VERIFICATION_RESULT -> REQUIRED;
            case OPERATOR_NOTICE -> IN_APP_ONLY;
            default -> IN_APP_ONLY;
        };
    }
}
