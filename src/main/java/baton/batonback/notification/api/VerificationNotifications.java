package baton.batonback.notification.api;

import java.util.UUID;

/** 사용자에게 검수 결과 안내 한 건을 예약한다. 민감한 신청 내용은 받지 않는다. */
public interface VerificationNotifications {

    /** 사건과 수신자가 같으면 알림과 발송 대기를 중복 추가하지 않는다. */
    void decided(UUID recipient, UUID verificationId);
}
