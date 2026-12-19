package baton.batonback.account.domain.account;

/**
 * 회원의 이용 상태다. 값은 ERD의 {@code account.status} 코드와 같다.
 *
 * <p>이메일 인증 여부는 이 값이 아니라 로그인 수단의 인증 완료 시각으로 구분한다.
 */
public enum AccountStatus {

    /** 정상 */
    ACTIVE,

    /** 정지 */
    SUSPENDED,

    /** 탈퇴 */
    WITHDRAWN
}
