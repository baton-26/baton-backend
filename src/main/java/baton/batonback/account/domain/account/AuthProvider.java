package baton.batonback.account.domain.account;

/**
 * 로그인 공급자다. 값은 ERD의 {@code auth_identity.provider} 코드와 같다.
 */
public enum AuthProvider {

    /** 구글 */
    GOOGLE,

    /** 카카오 */
    KAKAO,

    /** 네이버 */
    NAVER,

    /** 이메일과 비밀번호 */
    EMAIL
}
