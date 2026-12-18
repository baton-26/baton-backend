package baton.batonback.platform.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;

/**
 * 보안 필터에서 생긴 로그인·권한 오류를 공통 오류 형식으로 답한다.
 *
 * <p>필터는 컨트롤러보다 먼저 실행되어 공통 예외 처리기가 예외를 직접 받지 못한다.
 * 그래서 Spring MVC의 예외 처리 창구로 예외를 넘겨, 컨트롤러에서 생긴 오류와 같은 곳에서
 * 같은 형식의 응답을 만들게 한다.
 */
@Component
public class SecurityErrorResponder implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final HandlerExceptionResolver exceptionResolver;

    /**
     * 응답 작성을 맡길 예외 처리 창구를 받는다.
     *
     * @param exceptionResolver Spring MVC가 등록한 예외 처리 창구. 같은 타입의 빈이 여럿이라 이름으로 고른다
     */
    public SecurityErrorResponder(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.exceptionResolver = exceptionResolver;
    }

    /**
     * 로그인하지 않은 요청에 401로 답한다.
     *
     * @param request 거부된 요청
     * @param response 오류를 쓸 응답
     * @param exception 인증 실패
     * @throws IOException 응답을 쓰지 못한 경우
     */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException {
        respond(request, response, exception, HttpServletResponse.SC_UNAUTHORIZED);
    }

    /**
     * 로그인은 했지만 역할이 맞지 않는 요청에 403으로 답한다.
     *
     * @param request 거부된 요청
     * @param response 오류를 쓸 응답
     * @param exception 권한 부족
     * @throws IOException 응답을 쓰지 못한 경우
     */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException exception) throws IOException {
        respond(request, response, exception, HttpServletResponse.SC_FORBIDDEN);
    }

    /**
     * 예외 처리 창구에 응답 작성을 맡긴다.
     *
     * <p>창구가 예외를 처리하지 못하면 응답이 비어 성공처럼 보인다. 거부한 요청이 성공으로
     * 나가지 않도록 그때는 상태 코드만이라도 직접 보낸다.
     *
     * @param request 거부된 요청
     * @param response 오류를 쓸 응답
     * @param exception 거부한 이유
     * @param fallbackStatus 창구가 처리하지 못했을 때 보낼 상태 코드
     * @throws IOException 응답을 쓰지 못한 경우
     */
    private void respond(HttpServletRequest request, HttpServletResponse response, Exception exception,
            int fallbackStatus) throws IOException {
        if (exceptionResolver.resolveException(request, response, null, exception) == null
                && !response.isCommitted()) {
            response.sendError(fallbackStatus);
        }
    }
}
