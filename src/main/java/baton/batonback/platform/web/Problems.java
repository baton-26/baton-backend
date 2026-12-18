package baton.batonback.platform.web;

import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.FieldViolation;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

import java.net.URI;
import java.util.List;

/**
 * 공통 오류 형식의 응답 본문을 만든다.
 *
 * <p>형식은 API 규칙({@code docs/convention/api-convention.md} 5장)을 따른다.
 * 표준 항목({@code type}, {@code title}, {@code status}, {@code detail}, {@code instance})에
 * 바톤의 {@code code}와 입력란별 오류 {@code errors}를 더한다.
 * {@code instance}는 응답을 쓰는 Spring MVC가 요청 경로로 채운다.
 */
final class Problems {

    /** 오류의 종류를 주소로 구분하지 않는다는 표준 값이다. 문서의 예시와 같게 항상 넣는다. */
    private static final URI BLANK_TYPE = URI.create("about:blank");

    /** 인스턴스를 만들지 않는 도구 클래스다. */
    private Problems() {
    }

    /**
     * 오류 코드와 설명을 직접 정해 본문을 만든다.
     *
     * @param status HTTP 상태 코드
     * @param code 응답의 {@code code}
     * @param detail 사용자에게 보여 줄 설명
     * @param violations 입력란별 오류. 비어 있으면 {@code errors}를 넣지 않는다
     * @return 공통 오류 형식의 본문
     */
    static ProblemDetail of(HttpStatusCode status, String code, String detail, List<FieldViolation> violations) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(BLANK_TYPE);
        problem.setProperty("code", code);
        if (!violations.isEmpty()) {
            problem.setProperty("errors", violations);
        }
        return problem;
    }

    /**
     * 상태 코드만 아는 오류의 본문을 만든다. 코드와 설명은 상태 코드에 맞는 공통 오류 코드에서 가져온다.
     *
     * <p>프레임워크가 만든 설명은 입력값이나 내부 이름을 담을 수 있어 쓰지 않는다.
     *
     * @param status HTTP 상태 코드
     * @param violations 입력란별 오류
     * @return 공통 오류 형식의 본문
     */
    static ProblemDetail of(HttpStatusCode status, List<FieldViolation> violations) {
        CommonErrorCode code = commonCodeOf(status);
        return of(status, code.code(), code.message(), violations);
    }

    /**
     * 상태 코드에 맞는 공통 오류 코드를 고른다.
     *
     * @param status HTTP 상태 코드
     * @return 표에 따로 없는 4xx는 {@code REQUEST_INVALID}, 그 밖은 {@code SERVER_ERROR}
     */
    private static CommonErrorCode commonCodeOf(HttpStatusCode status) {
        return switch (status.value()) {
            case 401 -> CommonErrorCode.AUTH_LOGIN_REQUIRED;
            case 403 -> CommonErrorCode.AUTH_FORBIDDEN;
            case 404 -> CommonErrorCode.RESOURCE_NOT_FOUND;
            case 405, 406, 415 -> CommonErrorCode.REQUEST_NOT_SUPPORTED;
            default -> status.is4xxClientError() ? CommonErrorCode.REQUEST_INVALID : CommonErrorCode.SERVER_ERROR;
        };
    }
}
