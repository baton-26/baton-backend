package baton.batonback.account.domain.challenge;

/**
 * 일회성 인증의 목적이다. 값은 ERD의 {@code auth_challenge.purpose} 코드와 같다.
 */
public enum ChallengePurpose {

    /** 이메일 소유 확인 */
    EMAIL_VERIFY,

    /** 소셜 회원의 알림 수신 주소 확인 */
    NOTIFICATION_EMAIL_VERIFY,

    /** 비밀번호 재설정 */
    PASSWORD_RESET,

    /** 전화번호 확인 */
    PHONE_VERIFY
}
