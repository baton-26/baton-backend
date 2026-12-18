package baton.batonback.account.domain.account;

import baton.batonback.account.domain.InvalidValueException;

/**
 * 회원 역할이다. 값은 ERD의 {@code account.role} 코드와 같다.
 */
public enum AccountRole {

    /** 학원 원장 */
    OWNER(true),

    /** 강사 */
    INSTRUCTOR(true),

    /** 운영자. 가입 화면으로는 만들 수 없다. */
    OPERATOR(false);

    /** 가입 화면에서 직접 고를 수 있는 역할인지 여부 */
    private final boolean selfSignUpAllowed;

    /**
     * @param selfSignUpAllowed 가입 화면에서 직접 고를 수 있으면 {@code true}
     */
    AccountRole(boolean selfSignUpAllowed) {
        this.selfSignUpAllowed = selfSignUpAllowed;
    }

    /**
     * 가입 요청의 역할 코드를 역할로 바꾼다. 원장과 강사만 직접 가입할 수 있다.
     *
     * @param code 요청에 담긴 역할 코드. 예: {@code OWNER}
     * @return 가입할 수 있는 역할
     * @throws InvalidValueException 모르는 코드이거나 직접 가입할 수 없는 역할일 때
     */
    public static AccountRole forSignUp(String code) {
        for (AccountRole role : values()) {
            if (role.selfSignUpAllowed && role.name().equals(code)) {
                return role;
            }
        }
        throw new InvalidValueException("UNSUPPORTED_ROLE", "가입할 수 있는 역할은 원장(OWNER) 또는 강사(INSTRUCTOR)입니다.");
    }

    /**
     * 가입 화면에서 직접 고를 수 있는 역할인지 알려 준다.
     *
     * @return 원장과 강사는 {@code true}, 운영자는 {@code false}
     */
    public boolean isSelfSignUpAllowed() {
        return selfSignUpAllowed;
    }
}
