package baton.batonback.account.domain;

import baton.batonback.shared.ErrorCode;

/**
 * 회원 모듈의 오류 코드다. 이름이 곧 응답의 {@code code}다.
 *
 * <p>한번 정한 코드의 뜻은 바꾸지 않는다. 화면이 이 값으로 분기한다.
 */
public enum AccountErrorCode implements ErrorCode {

    /** 신규 가입을 중단한 동안에는 이메일 등록 여부를 구분하지 않는다. */
    ACCOUNT_SIGNUP_DISABLED(403, "현재 신규 회원가입을 받지 않습니다."),

    /** 가입하려는 이메일로 이미 가입한 회원이 있다. 인증을 마치지 않은 가입도 포함한다. */
    ACCOUNT_EMAIL_ALREADY_REGISTERED(409, "이미 가입된 이메일입니다."),

    /** 다른 브라우저의 가입이 먼저 완료된 경우 다시 소셜 인증을 시작한다. */
    ACCOUNT_SOCIAL_ALREADY_REGISTERED(409, "이미 가입한 소셜 계정입니다. 다시 로그인해 주세요."),

    /** 등록하지 않은 제공자는 로그인 시작과 콜백 양쪽에서 거절한다. */
    AUTH_SOCIAL_UNAVAILABLE(404, "현재 사용할 수 없는 로그인 방식입니다."),

    /** 실패 원인이나 제공자 응답은 공개하지 않는다. */
    AUTH_SOCIAL_INVALID(400, "소셜 인증을 확인할 수 없습니다. 로그인을 다시 시작해 주세요."),

    /** 유효한 요청에 대한 사용자 취소다. */
    AUTH_SOCIAL_CANCELLED(400, "소셜 로그인을 취소했습니다."),

    /** 링크가 틀린 이유를 구분해 인증 요청이나 회원의 상태를 드러내지 않는다. */
    ACCOUNT_EMAIL_VERIFICATION_INVALID(400, "사용할 수 없는 인증 링크입니다. 필요하면 인증 메일을 다시 요청해 주세요."),

    /** 인증에 필요한 Redis에 접근하지 못했을 때 API 공통 규칙의 503으로 답한다. */
    AUTH_RESET_INVALID(400, "사용할 수 없는 재설정 링크입니다."),
    AUTH_INVALID_CREDENTIALS(401, "이메일 또는 비밀번호를 확인해 주세요."),
    AUTH_EMAIL_UNVERIFIED(403, "이메일 인증을 먼저 완료해 주세요."),
    AUTH_LOGIN_LIMITED(429, "잠시 뒤 다시 로그인해 주세요."),
    AUTH_ACCESS_EXPIRED(401, "접근 토큰이 만료되었습니다."),
    ACCOUNT_SUSPENDED(403, "이용이 정지된 회원입니다."),
    SERVICE_UNAVAILABLE(503, "지금은 요청을 처리할 수 없습니다. 잠시 뒤 다시 시도해 주세요.");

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
