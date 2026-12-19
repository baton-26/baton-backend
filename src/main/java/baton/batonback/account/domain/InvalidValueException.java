package baton.batonback.account.domain;

/**
 * 입력한 값이 업무 규칙에 맞지 않을 때 도메인 객체가 던지는 예외다.
 *
 * <p>어느 입력란의 값인지는 도메인이 알지 못한다. 요청을 처리하는 쪽({@code application})이
 * 입력란 이름을 붙여 응답의 {@code errors}로 옮긴다. 문구는 그대로 응답에 실리므로
 * 입력한 값 자체(이메일, 비밀번호 등)를 넣지 않는다.
 */
public class InvalidValueException extends RuntimeException {

    /** 응답의 입력란 오류 코드. 영어 대문자와 밑줄로 쓴다. 예: {@code SIZE} */
    private final String code;

    /**
     * 규칙에 맞지 않는 값을 알리는 예외를 만든다.
     *
     * @param code 입력란 오류 코드
     * @param message 사용자에게 보여 줄 문구. 입력한 값을 넣지 않는다
     */
    public InvalidValueException(String code, String message) {
        super(message);
        this.code = code;
    }

    /**
     * 입력란 오류 코드를 반환한다.
     *
     * @return 영어 대문자와 밑줄로 된 코드
     */
    public String code() {
        return code;
    }
}
