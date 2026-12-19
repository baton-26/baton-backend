package baton.batonback.shared;

import java.util.Objects;

/**
 * 입력란 하나의 오류다. 오류 응답의 {@code errors} 배열 한 칸으로 그대로 나간다.
 *
 * <p>응답에 그대로 나가므로 {@code message}에 개인정보, SQL, 내부 클래스 이름을 넣지 않는다.
 *
 * @param field 오류가 난 입력란의 이름. 요청 본문의 필드 이름과 같다. 예: {@code closesAt}
 * @param code 입력란 오류의 종류를 나타내는 영어 대문자. 예: {@code PAST}, {@code NOT_BLANK}
 * @param message 사용자에게 보여 줄 설명
 */
public record FieldViolation(String field, String code, String message) {

    /** 세 값이 모두 있어야 화면이 입력란에 오류를 표시할 수 있으므로 빈 값을 받지 않는다. */
    public FieldViolation {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
    }
}
