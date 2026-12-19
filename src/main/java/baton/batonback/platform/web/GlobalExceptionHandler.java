package baton.batonback.platform.web;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.ErrorCode;
import baton.batonback.shared.FieldViolation;
import org.jspecify.annotations.Nullable;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 모든 예외를 공통 오류 형식으로 바꿔 답한다.
 *
 * <p>업무 예외는 예외가 가진 오류 코드로, 그 밖의 예외는 상태 코드에 맞는 공통 오류 코드로 답한다.
 * 필터에서 생긴 로그인·권한 오류도 {@code SecurityErrorResponder}가 이 클래스로 넘기므로
 * 오류 형식을 만드는 곳은 여기 하나다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    /** 원인 예외를 따라가는 최대 깊이다. 원인이 서로를 가리켜도 끝나게 한다. */
    private static final int MAX_CAUSE_DEPTH = 10;

    /** 형식이 맞지 않는 입력란에 쓰는 문구다. 변환 실패의 기본 문구는 내부 클래스 이름을 담아 쓰지 않는다. */
    private static final String TYPE_MISMATCH_MESSAGE = "형식이 올바르지 않습니다.";

    /** 검사 문구가 없을 때 쓰는 문구다. */
    private static final String DEFAULT_FIELD_MESSAGE = "값이 올바르지 않습니다.";

    /**
     * 업무 규칙에 맞지 않는 요청에 답한다.
     *
     * @param exception 오류 코드와 입력란별 오류를 가진 업무 예외
     * @param request 현재 요청
     * @return 예외의 오류 코드가 정한 상태 코드와 본문
     */
    @ExceptionHandler(BusinessException.class)
    public @Nullable ResponseEntity<Object> handleBusinessException(BusinessException exception, WebRequest request) {
        ErrorCode code = exception.errorCode();
        HttpStatusCode status = HttpStatusCode.valueOf(code.status());
        return respond(exception, status, Problems.of(status, code.code(), code.message(), exception.violations()),
                new HttpHeaders(), request);
    }

    /** 두 요청이 동시에 같은 버전을 바꿨을 때도 업무 버전 불일치와 같은 응답을 보낸다. */
    @ExceptionHandler(org.springframework.dao.OptimisticLockingFailureException.class)
    public @Nullable ResponseEntity<Object> concurrentChange(Exception failure, WebRequest request) {
        return handleBusinessException(new BusinessException(CommonErrorCode.STATE_CONFLICT), request);
    }

    /**
     * 로그인하지 않았거나 로그인 정보가 무효인 요청에 401로 답한다.
     *
     * @param exception 인증 실패
     * @param request 현재 요청
     * @return 401과 {@code AUTH_LOGIN_REQUIRED}
     */
    @ExceptionHandler(AuthenticationException.class)
    public @Nullable ResponseEntity<Object> handleAuthenticationException(AuthenticationException exception,
            WebRequest request) {
        return respond(exception, HttpStatus.UNAUTHORIZED, List.of(), new HttpHeaders(), request);
    }

    /**
     * 로그인은 했지만 역할이 맞지 않는 요청에 403으로 답한다.
     *
     * @param exception 권한 부족
     * @param request 현재 요청
     * @return 403과 {@code AUTH_FORBIDDEN}
     */
    @ExceptionHandler(AccessDeniedException.class)
    public @Nullable ResponseEntity<Object> handleAccessDeniedException(AccessDeniedException exception,
            WebRequest request) {
        return respond(exception, HttpStatus.FORBIDDEN, List.of(), new HttpHeaders(), request);
    }

    /**
     * 따로 처리하지 않은 모든 예외에 500으로 답한다. 원인은 응답에 담지 않는다.
     *
     * @param exception 예상하지 못한 예외
     * @param request 현재 요청
     * @return 500과 {@code SERVER_ERROR}
     */
    @ExceptionHandler(Exception.class)
    public @Nullable ResponseEntity<Object> handleUnexpectedException(Exception exception, WebRequest request) {
        return respond(exception, HttpStatus.INTERNAL_SERVER_ERROR, List.of(), new HttpHeaders(), request);
    }

    /**
     * 요청 본문의 값 검사 실패에 입력란별 오류를 붙여 답한다.
     *
     * @param exception {@code @Valid}로 검사한 본문의 오류
     * @param headers 프레임워크가 정한 응답 헤더
     * @param status 프레임워크가 정한 상태 코드
     * @param request 현재 요청
     * @return 400과 {@code errors}
     */
    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return respond(exception, status, violationsOf(exception.getFieldErrors()), headers, request);
    }

    /**
     * 컨트롤러 메서드의 인자에 직접 건 값 검사 실패에 입력란별 오류를 붙여 답한다.
     *
     * <p>쿼리 문자열이나 경로 값에 검사를 걸면 본문의 검사 오류도 이 예외로 함께 온다.
     *
     * @param exception 인자별 검사 결과
     * @param headers 프레임워크가 정한 응답 헤더
     * @param status 프레임워크가 정한 상태 코드
     * @param request 현재 요청
     * @return 400과 {@code errors}
     */
    @Override
    protected @Nullable ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException exception, HttpHeaders headers, HttpStatusCode status,
            WebRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        for (ParameterValidationResult result : exception.getParameterValidationResults()) {
            if (result instanceof ParameterErrors errors) {
                violations.addAll(violationsOf(errors.getFieldErrors()));
                continue;
            }
            String parameter = result.getMethodParameter().getParameterName();
            if (parameter == null) {
                continue;
            }
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                violations.add(new FieldViolation(parameter, constraintCodeOf(error), messageOf(error)));
            }
        }
        return respond(exception, status, violations, headers, request);
    }

    /**
     * 프레임워크가 처리한 나머지 예외(없는 주소, 지원하지 않는 메서드, 읽을 수 없는 본문 등)를
     * 공통 오류 형식으로 답한다.
     *
     * <p>프레임워크가 만든 본문은 쓰지 않는다. 설명에 입력값이나 내부 이름이 들어갈 수 있기 때문이다.
     *
     * @param exception 프레임워크가 처리한 예외
     * @param body 프레임워크가 만든 본문. 쓰지 않는다
     * @param headers 프레임워크가 정한 응답 헤더. 405의 {@code Allow} 등을 유지한다
     * @param status 프레임워크가 정한 상태 코드
     * @param request 현재 요청
     * @return 상태 코드에 맞는 공통 오류 응답
     */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(Exception exception, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return respond(exception, status, List.of(), headers, request);
    }

    /**
     * 상태 코드에 맞는 공통 오류 코드로 응답을 만든다.
     *
     * @param exception 원인 예외
     * @param status HTTP 상태 코드
     * @param violations 입력란별 오류
     * @param headers 응답 헤더
     * @param request 현재 요청
     * @return 공통 오류 응답. 응답을 이미 보내기 시작했으면 {@code null}
     */
    private @Nullable ResponseEntity<Object> respond(Exception exception, HttpStatusCode status,
            List<FieldViolation> violations, HttpHeaders headers, WebRequest request) {
        return respond(exception, status, Problems.of(status, violations), headers, request);
    }

    /**
     * 만든 본문으로 응답을 내보낸다. 서버 오류는 기록한다.
     *
     * <p>이 클래스가 만든 본문을 다시 바꾸지 않도록 부모 클래스의 처리로 바로 넘긴다.
     *
     * @param exception 원인 예외
     * @param status HTTP 상태 코드
     * @param body 공통 오류 형식의 본문
     * @param headers 응답 헤더
     * @param request 현재 요청
     * @return 공통 오류 응답. 응답을 이미 보내기 시작했으면 {@code null}
     */
    private @Nullable ResponseEntity<Object> respond(Exception exception, HttpStatusCode status, Object body,
            HttpHeaders headers, WebRequest request) {
        if (status.is5xxServerError()) {
            logServerError(exception, request);
        }
        return super.handleExceptionInternal(exception, body, headers, status, request);
    }

    /**
     * 서버 오류를 기록한다.
     *
     * <p>예외 메시지는 DB 오류에 섞인 입력값처럼 개인정보를 담을 수 있다. 그래서 기본 로그에는
     * 예외 종류와 발생 위치만 남기고, 메시지를 포함한 전체 내용은 DEBUG 수준에서만 남긴다.
     *
     * @param exception 원인 예외
     * @param request 현재 요청
     */
    private void logServerError(Exception exception, WebRequest request) {
        logger.error("처리하지 못한 예외: " + describe(request), outlineOf(exception, 0));
        if (logger.isDebugEnabled()) {
            logger.debug("처리하지 못한 예외의 전체 내용", exception);
        }
    }

    /**
     * 로그에 남길 요청 정보를 만든다. 쿼리 문자열과 본문은 넣지 않는다.
     *
     * @param request 현재 요청
     * @return HTTP 메서드와 경로
     */
    private static String describe(WebRequest request) {
        if (request instanceof ServletWebRequest servletRequest) {
            return servletRequest.getRequest().getMethod() + " " + servletRequest.getRequest().getRequestURI();
        }
        return request.getDescription(false);
    }

    /**
     * 예외에서 메시지를 뺀 사본을 만든다. 원인 예외도 같은 방식으로 옮긴다.
     *
     * @param source 원래 예외
     * @param depth 지금까지 따라간 원인의 깊이
     * @return 예외 종류와 발생 위치만 가진 사본
     */
    private static ExceptionOutline outlineOf(Throwable source, int depth) {
        Throwable cause = source.getCause();
        boolean followCause = cause != null && cause != source && depth < MAX_CAUSE_DEPTH;
        ExceptionOutline outline = new ExceptionOutline(source.getClass().getName(),
                followCause ? outlineOf(cause, depth + 1) : null);
        outline.setStackTrace(source.getStackTrace());
        return outline;
    }

    /**
     * 입력란 오류를 응답 형식으로 옮긴다.
     *
     * @param errors Spring이 모은 입력란 오류
     * @return 응답의 {@code errors}에 넣을 목록
     */
    private static List<FieldViolation> violationsOf(List<FieldError> errors) {
        return errors.stream()
                .map(error -> new FieldViolation(error.getField(), constraintCodeOf(error),
                        error.isBindingFailure() ? TYPE_MISMATCH_MESSAGE : messageOf(error)))
                .toList();
    }

    /**
     * 검사 이름을 입력란 오류 코드로 바꾼다. 예: {@code NotBlank} → {@code NOT_BLANK}
     *
     * @param error 검사 오류. 코드 목록의 마지막 값이 검사 이름이다
     * @return 영어 대문자와 밑줄로 된 코드
     */
    private static String constraintCodeOf(MessageSourceResolvable error) {
        String[] codes = error.getCodes();
        if (codes == null || codes.length == 0) {
            return "INVALID";
        }
        return codes[codes.length - 1]
                .replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .toUpperCase(Locale.ROOT);
    }

    /**
     * 검사 오류의 문구를 꺼낸다.
     *
     * @param error 검사 오류
     * @return 검사에 정한 문구. 없으면 기본 문구
     */
    private static String messageOf(MessageSourceResolvable error) {
        String message = error.getDefaultMessage();
        return message == null ? DEFAULT_FIELD_MESSAGE : message;
    }

    /**
     * 예외 종류와 발생 위치만 가진 로그용 예외다. 원래 예외의 메시지는 옮기지 않는다.
     */
    private static final class ExceptionOutline extends RuntimeException {

        /**
         * 로그용 예외를 만든다.
         *
         * @param type 원래 예외의 클래스 이름
         * @param cause 같은 방식으로 옮긴 원인. 없으면 {@code null}
         */
        private ExceptionOutline(String type, @Nullable ExceptionOutline cause) {
            super(type, cause, false, true);
        }
    }
}
