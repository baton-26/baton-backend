package baton.batonback.account.domain;

import baton.batonback.shared.ErrorCode;

/**
 * 회원 모듈의 업무 오류 코드다. 이름이 곧 응답의 {@code code}이며 {@code ACCOUNT_이유} 형태로 쓴다.
 *
 * <p>한번 정한 코드의 뜻은 바꾸지 않는다. 화면이 이 값으로 분기한다.
 */
public enum AccountErrorCode implements ErrorCode {

    /** 가입하려는 이메일로 이미 가입한 회원이 있다. 인증을 마치지 않은 가입도 포함한다. */
    ACCOUNT_EMAIL_ALREADY_REGISTERED(409, "이미 가입된 이메일입니다.");

    private final int status;
    private final String message;

    /**
     * @param status HTTP 상태 코드
     * @param message 사용자에게 보여 줄 문구
     */
    AccountErrorCode(int status, String message) {
        this.status = status;
        this.message = message;
    }

    /** {@inheritDoc} */
    @Override
    public String code() {
        return name();
    }

    /** {@inheritDoc} */
    @Override
    public int status() {
        return status;
    }

    /** {@inheritDoc} */
    @Override
    public String message() {
        return message;
    }
}
