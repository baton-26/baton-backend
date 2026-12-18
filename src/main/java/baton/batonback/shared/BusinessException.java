package baton.batonback.shared;

import java.util.List;
import java.util.Objects;

/**
 * 업무 규칙에 맞지 않아 요청을 처리할 수 없을 때 던지는 예외다.
 *
 * <p>공통 예외 처리기가 {@link ErrorCode}의 상태 코드와 설명으로 오류 응답을 만든다.
 * 예외 메시지는 오류 코드의 기본 설명과 같고 응답의 {@code detail}로 나간다.
 * 그래서 요청한 사람의 입력값이나 개인정보를 이 예외에 담지 않는다.
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    private final List<FieldViolation> violations;

    /**
     * 입력란별 오류가 없는 업무 예외를 만든다.
     *
     * @param errorCode 응답에 쓸 오류 코드
     */
    public BusinessException(ErrorCode errorCode) {
        this(errorCode, List.of());
    }

    /**
     * 입력란별 오류를 함께 알리는 업무 예외를 만든다.
     *
     * @param errorCode 응답에 쓸 오류 코드
     * @param violations 입력란별 오류. 응답의 {@code errors}가 된다
     */
    public BusinessException(ErrorCode errorCode, List<FieldViolation> violations) {
        super(Objects.requireNonNull(errorCode, "errorCode").message());
        this.errorCode = errorCode;
        this.violations = List.copyOf(violations);
    }

    /**
     * 응답에 쓸 오류 코드를 반환한다.
     *
     * @return 오류 코드
     */
    public ErrorCode errorCode() {
        return errorCode;
    }

    /**
     * 입력란별 오류를 반환한다.
     *
     * @return 바꿀 수 없는 목록. 없으면 빈 목록
     */
    public List<FieldViolation> violations() {
        return violations;
    }
}
