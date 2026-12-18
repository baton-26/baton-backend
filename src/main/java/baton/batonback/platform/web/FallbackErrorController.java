package baton.batonback.platform.web;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/**
 * Spring MVC 밖에서 생긴 오류를 공통 오류 형식으로 답한다.
 *
 * <p>필터가 요청을 거부하거나 예외가 컨트롤러 밖으로 나가면 서버(Tomcat)가 요청을 오류 주소로
 * 다시 넘긴다. 이때는 {@link GlobalExceptionHandler}가 관여하지 못하므로 여기서 같은 형식을 만든다.
 * Spring Boot의 기본 오류 응답(형식이 다르다)을 이 클래스가 대신한다.
 */
@RestController
public class FallbackErrorController implements ErrorController {

    /**
     * 서버가 넘긴 상태 코드로 오류 응답을 만든다.
     *
     * <p>오류 주소를 직접 호출하면 서버가 넘긴 상태 코드가 없다. 이때는 없는 주소로 답한다.
     *
     * @param request 서버가 오류 주소로 다시 넘긴 요청
     * @return 상태 코드에 맞는 공통 오류 응답. {@code instance}는 처음 요청한 경로다
     */
    @RequestMapping("${spring.web.error.path:${error.path:/error}}")
    public ResponseEntity<ProblemDetail> error(HttpServletRequest request) {
        HttpStatusCode status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer code
                ? HttpStatusCode.valueOf(code)
                : HttpStatus.NOT_FOUND;
        ProblemDetail problem = Problems.of(status, List.of());
        problem.setInstance(originalPathOf(request));
        return ResponseEntity.status(status).body(problem);
    }

    /**
     * 처음 요청한 경로를 꺼낸다. 지금 요청의 경로는 오류 주소이므로 쓰지 않는다.
     *
     * @param request 서버가 오류 주소로 다시 넘긴 요청
     * @return 처음 요청한 경로. 알 수 없거나 주소 형식이 아니면 {@code null}
     */
    private static @Nullable URI originalPathOf(HttpServletRequest request) {
        if (!(request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String path)) {
            return null;
        }
        try {
            return URI.create(path);
        } catch (IllegalArgumentException exception) {
            // 거부된 요청의 경로는 주소 형식이 아닐 수 있다. 오류 응답을 만들다 다시 실패하지 않게 한다.
            return null;
        }
    }
}
