package baton.batonback.notification.infrastructure;

import baton.batonback.notification.application.query.NotificationInbox.Scope;
import baton.batonback.platform.CurrentUser;

/** 수신자 조건에 더할 접근 범위다. 역할이 바뀌어도 운영자 알림을 일반 알림으로 읽을 수 없다. */
public enum InboxVisibility {
    MEMBER, OPERATOR, PRIVACY_FAILURES;

    /** 일반 알림함 조회와 읽음 처리는 서버가 확인한 현재 역할을 따른다. */
    public static InboxVisibility personal(CurrentUser user) {
        return "OPERATOR".equals(user.role()) ? OPERATOR : MEMBER;
    }

    /** 개인정보 정리 범위는 운영자만 지정할 수 있다. */
    public static InboxVisibility forQuery(CurrentUser user, Scope scope) {
        if (scope == Scope.PRIVACY_CLEANUP) {
            user.require("OPERATOR");
            return PRIVACY_FAILURES;
        }
        return personal(user);
    }

    /** 목록·개수·읽음 갱신 모두 같은 종류 제한을 사용한다. */
    public String condition() {
        return restrict("n.kind");
    }

    /** 다른 범위의 알림을 커서로 쓰지 못하게 하되 읽은 시각은 비교하지 않는다. */
    public String cursorCondition() {
        return restrict("c.kind");
    }

    /** 조회문에 고정한 필드명만 받아 본문과 커서에 같은 규칙을 적용한다. */
    private String restrict(String field) {
        return switch (this) {
            case MEMBER -> " and " + field + " <> 'PRIVACY_CLEANUP_FAILED'";
            case OPERATOR -> "";
            case PRIVACY_FAILURES -> " and " + field + " = 'PRIVACY_CLEANUP_FAILED'";
        };
    }
}
