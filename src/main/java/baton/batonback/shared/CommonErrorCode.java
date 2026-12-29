package baton.batonback.shared;

/**
 * 모든 모듈이 함께 쓰는 오류 코드다.
 *
 * <p>코드의 뜻은 API 규칙({@code docs/convention/api-convention.md} 5장)의 표와 같아야 한다.
 * 화면이 이 값으로 분기하므로 이름과 뜻을 바꾸지 않는다. 새 코드는 추가만 한다.
 */
public enum CommonErrorCode implements ErrorCode {

    /** 요청의 형식이 틀렸거나 값 검사를 통과하지 못했다. */
    REQUEST_INVALID(400, "요청 형식이나 값이 올바르지 않습니다."),

    /** 로그인 기록이 없거나 무효다. 화면은 다시 로그인하도록 안내한다. */
    AUTH_LOGIN_REQUIRED(401, "로그인이 필요합니다."),

    /** 로그인은 했지만 이 기능을 쓸 수 있는 역할이 아니다. */
    AUTH_FORBIDDEN(403, "이 기능을 사용할 권한이 없습니다."),

    /** 대상이 없거나, 있어도 요청한 사람이 볼 수 없다. 둘을 구분하지 않는다. */
    RESOURCE_NOT_FOUND(404, "요청한 대상을 찾을 수 없습니다."),

    /**
     * 지원하지 않는 방식의 요청이다.
     *
     * <p>HTTP 메서드(405), 응답 형식(406), 본문 형식(415)이 맞지 않을 때 함께 쓴다.
     * 실제 상태 코드는 요청에 따라 달라지고, 여기의 405는 대표값이다.
     */
    REQUEST_NOT_SUPPORTED(405, "지원하지 않는 방식의 요청입니다."),

    /** 먼저 저장한 변경을 덮어쓰거나 허용되지 않는 전이를 할 수 없다. */
    STATE_CONFLICT(409, "현재 상태에서는 처리할 수 없습니다. 최신 내용을 다시 확인해 주세요."),

    /** 필수 외부 저장소의 일시 장애로 요청을 계속할 수 없다. */
    SERVICE_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요."),

    /** 서버가 요청을 처리하지 못했다. 원인은 응답에 담지 않는다. */
    SERVER_ERROR(500, "요청을 처리하지 못했습니다. 잠시 뒤 다시 시도해 주세요.");

    private final int status;
    private final String message;

    /**
     * 오류 코드를 만든다.
     *
     * @param status HTTP 상태 코드
     * @param message 사용자에게 보여 줄 기본 설명
     */
    CommonErrorCode(int status, String message) {
        this.status = status;
        this.message = message;
    }

    /** {@inheritDoc} enum 상수의 이름을 그대로 쓴다. */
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
