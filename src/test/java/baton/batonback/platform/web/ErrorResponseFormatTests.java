package baton.batonback.platform.web;

import baton.batonback.platform.security.SecurityConfiguration;
import baton.batonback.platform.security.SecurityErrorResponder;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.ErrorCode;
import baton.batonback.shared.FieldViolation;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 오류 응답이 API 규칙({@code docs/convention/api-convention.md} 5장)의 형식으로 나가는지 검사한다.
 *
 * <p>웹 계층과 보안 설정만 띄우므로 DB와 Redis 없이 실행된다. 검사에 쓰는 컨트롤러는
 * 이 테스트에만 있고, 직접 고른 클래스만 불러와서 다른 테스트의 구성에 섞이지 않는다.
 */
// 실행 구성과 같게 임시 계정을 만드는 자동 설정을 뺀다. 이 테스트 구성은 시작 클래스의 제외 설정을 따르지 않는다.
@WebMvcTest(useDefaultFilters = false, excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import({GlobalExceptionHandler.class, FallbackErrorController.class, SecurityConfiguration.class,
        SecurityErrorResponder.class, ErrorResponseFormatTests.SampleController.class})
@ExtendWith(OutputCaptureExtension.class)
class ErrorResponseFormatTests {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private baton.batonback.platform.AccessVerifier verifier;

    /** 응답과 로그 어디에도 나가면 안 되는 예외 메시지다. */
    private static final String SECRET_MESSAGE = "응답에 나가면 안 되는 내부 사정";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SecurityErrorResponder securityErrorResponder;

    /** 업무 예외는 예외가 가진 오류 코드, 상태 코드, 입력란별 오류로 답한다. */
    @Test
    @WithMockUser
    void businessExceptionUsesItsErrorCode() throws Exception {
        mockMvc.perform(get("/samples/business"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value("현재 상태에서는 할 수 없습니다."))
                .andExpect(jsonPath("$.instance").value("/samples/business"))
                .andExpect(jsonPath("$.code").value("SAMPLE_STATE_CONFLICT"))
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value("closesAt"))
                .andExpect(jsonPath("$.errors[0].code").value("PAST"))
                .andExpect(jsonPath("$.errors[0].message").value("지난 시각입니다."))
                // 더한 항목이 묶음 안이 아니라 본문 바로 아래에 나가야 한다.
                .andExpect(jsonPath("$.properties").doesNotExist());
    }

    /** 본문의 값 검사에 실패하면 입력란별 오류를 준다. 문구는 요청의 언어 설정과 관계없이 한국어다. */
    @Test
    @WithMockUser
    void invalidBodyListsFieldErrors() throws Exception {
        mockMvc.perform(post("/samples/body")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \" \", \"count\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(jsonPath("$.detail").value("요청 형식이나 값이 올바르지 않습니다."))
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[?(@.field == 'title')].code").value("NOT_BLANK"))
                .andExpect(jsonPath("$.errors[?(@.field == 'title')].message").value("공백일 수 없습니다"))
                .andExpect(jsonPath("$.errors[?(@.field == 'count')].code").value("MIN"));
    }

    /** 쿼리 문자열에 건 값 검사에 실패해도 같은 형식으로 준다. */
    @Test
    @WithMockUser
    void invalidParameterListsFieldErrors() throws Exception {
        mockMvc.perform(get("/samples/parameter").param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value("size"))
                .andExpect(jsonPath("$.errors[0].code").value("MIN"));
    }

    /** 읽을 수 없는 본문과 형식이 다른 값에는 입력값이나 내부 이름을 되돌려 주지 않는다. */
    @Test
    @WithMockUser
    void unreadableInputDoesNotEchoDetails() throws Exception {
        mockMvc.perform(post("/samples/body")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(jsonPath("$.detail").value("요청 형식이나 값이 올바르지 않습니다."))
                .andExpect(jsonPath("$.errors").doesNotExist());

        mockMvc.perform(get("/samples/parameter").param("size", "not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(content().string(not(containsString("not-a-number"))))
                .andExpect(content().string(not(containsString("java."))));
    }

    /** 예상하지 못한 예외는 500으로 답하고, 원인을 응답에 담지 않으며 로그에도 메시지를 남기지 않는다. */
    @Test
    @WithMockUser
    void unexpectedExceptionHidesItsCause(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/samples/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("SERVER_ERROR"))
                .andExpect(jsonPath("$.instance").value("/samples/unexpected"))
                .andExpect(content().string(not(containsString(SECRET_MESSAGE))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));

        // 로그에는 원인을 찾을 수 있게 예외 종류와 요청 경로를 남기고, 메시지는 남기지 않는다.
        assertThat(output.getAll())
                .contains("java.lang.IllegalStateException")
                .contains("GET /samples/unexpected")
                .doesNotContain(SECRET_MESSAGE);
    }

    /** 없는 주소와 지원하지 않는 메서드도 공통 오류 코드로 답한다. */
    @Test
    @WithMockUser
    void frameworkErrorsUseCommonCodes() throws Exception {
        mockMvc.perform(get("/samples/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.instance").value("/samples/missing"));

        mockMvc.perform(post("/samples/business"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")))
                .andExpect(jsonPath("$.code").value("REQUEST_NOT_SUPPORTED"));
    }

    /** 로그인하지 않은 요청은 컨트롤러에 닿기 전에 401로 답한다. */
    @Test
    void anonymousRequestGetsLoginRequired() throws Exception {
        mockMvc.perform(get("/samples/business"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("로그인이 필요합니다."))
                .andExpect(jsonPath("$.instance").value("/samples/business"))
                .andExpect(jsonPath("$.code").value("AUTH_LOGIN_REQUIRED"));
    }

    /** 컨트롤러 안에서 권한 부족이 생기면 403으로 답한다. */
    @Test
    @WithMockUser
    void accessDeniedInControllerGetsForbidden() throws Exception {
        mockMvc.perform(get("/samples/forbidden"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
                .andExpect(jsonPath("$.detail").value("이 기능을 사용할 권한이 없습니다."));
    }

    /**
     * 보안 필터가 권한 부족으로 거부할 때도 같은 형식으로 답한다.
     *
     * <p>역할로 주소를 나누는 규칙이 아직 없어 요청으로는 이 경로에 닿지 않는다. 처리기를 직접 부른다.
     */
    @Test
    void accessDeniedInFilterGetsForbidden() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/admin/samples");
        MockHttpServletResponse response = new MockHttpServletResponse();

        securityErrorResponder.handle(request, response, new AccessDeniedException("거부"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString())
                .contains("\"code\":\"AUTH_FORBIDDEN\"")
                .contains("\"instance\":\"/api/v1/admin/samples\"");
    }

    /** 서버가 오류 주소로 넘긴 요청은 넘겨받은 상태 코드와 처음 요청한 경로로 답한다. */
    @Test
    void errorDispatchKeepsStatusAndOriginalPath() throws Exception {
        mockMvc.perform(get("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 400)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/v1/rejected")
                        .with(request -> {
                            request.setDispatcherType(DispatcherType.ERROR);
                            return request;
                        }))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(jsonPath("$.instance").value("/api/v1/rejected"));
    }

    /** 오류 주소를 밖에서 직접 호출하면 다른 주소와 똑같이 로그인을 요구하고, 로그인했으면 없는 주소로 답한다. */
    @Test
    void errorPathIsNotAnOpenEndpoint() throws Exception {
        mockMvc.perform(get("/error"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_LOGIN_REQUIRED"));
    }

    /** 로그인한 사람이 오류 주소를 직접 호출하면 없는 주소로 답한다. */
    @Test
    @WithMockUser
    void errorPathCalledDirectlyIsNotFound() throws Exception {
        mockMvc.perform(get("/error"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    /** 검사에만 쓰는 오류 코드다. 모듈이 자기 영역의 코드를 만드는 방식과 같다. */
    enum SampleErrorCode implements ErrorCode {

        /** 현재 상태에서는 할 수 없는 요청이다. */
        SAMPLE_STATE_CONFLICT;

        /** {@inheritDoc} enum 상수의 이름을 그대로 쓴다. */
        @Override
        public String code() {
            return name();
        }

        /** {@inheritDoc} 현재 상태에서는 할 수 없다는 뜻의 409다. */
        @Override
        public int status() {
            return 409;
        }

        /** {@inheritDoc} */
        @Override
        public String message() {
            return "현재 상태에서는 할 수 없습니다.";
        }
    }

    /**
     * 값 검사에 쓰는 요청 본문이다.
     *
     * @param title 비울 수 없는 값
     * @param count 1 이상이어야 하는 값
     */
    record SampleRequest(@NotBlank String title, @Min(1) int count) {
    }

    /** 오류를 종류별로 일으키는 검사용 컨트롤러다. */
    @RestController
    @RequestMapping("/samples")
    static class SampleController {

        /** 입력란별 오류가 있는 업무 예외를 던진다. */
        @GetMapping("/business")
        void business() {
            throw new BusinessException(SampleErrorCode.SAMPLE_STATE_CONFLICT,
                    List.of(new FieldViolation("closesAt", "PAST", "지난 시각입니다.")));
        }

        /**
         * 본문의 값을 검사한다.
         *
         * @param request 검사할 본문
         */
        @PostMapping("/body")
        void body(@Valid @RequestBody SampleRequest request) {
        }

        /**
         * 쿼리 문자열의 값을 검사한다.
         *
         * @param size 1 이상이어야 하는 값
         */
        @GetMapping("/parameter")
        void parameter(@RequestParam @Min(1) int size) {
        }

        /** 처리하지 않는 예외를 던진다. */
        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException(SECRET_MESSAGE);
        }

        /** 컨트롤러 안에서 권한 부족을 일으킨다. */
        @GetMapping("/forbidden")
        void forbidden() {
            throw new AccessDeniedException("거부");
        }
    }
}
