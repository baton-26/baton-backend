package baton.batonback;

import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.VerificationMailPort;
import jakarta.servlet.http.Cookie;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 역할별 브라우저로 실제 보안 필터를 거친다. 실패하더라도 메일 인증값이나 쿠키를 출력하지 않는다. */
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
abstract class WebJourneySupport extends AuthenticatedApiSupport {

    @Autowired private JsonMapper json;
    @MockitoBean private VerificationMailPort mail;
    private final Map<String, EmailVerificationMail> inbox = new HashMap<>();

    /** 가입 커밋 뒤 발송을 요청한 메일만 수신자별로 보관한다. */
    @BeforeEach
    void receiveVerificationMail() {
        doAnswer(call -> {
            EmailVerificationMail message = call.getArgument(0);
            inbox.put(message.recipient().value(), message);
            return null;
        }).when(mail).sendEmailVerification(any());
    }

    /** 새 회원이 자기 메일의 링크를 확인하고 웹 로그인까지 마친다. */
    protected Browser register(String role) throws Exception {
        var browser = new Browser();
        String email = address(UUID.randomUUID());
        var account = browser.send(post("/api/v1/accounts"), """
                {"email":"%s","password":"%s","role":"%s","agreedTerms":[
                  {"type":"SERVICE_TERMS","version":"0.1"},{"type":"PRIVACY_POLICY","version":"0.1"}]}
                """.formatted(email, PASSWORD, role), 201);
        var letter = inbox.remove(email);
        assertThat(letter).as("가입 인증 메일").isNotNull();
        browser.send(post("/api/v1/email-verifications/confirm"),
                Map.of("challengeId", letter.challengeId(), "token", letter.secret().value()), 204);
        browser.login(email, account.get("id").asString(), role);
        return browser;
    }

    /** 공개 가입 경로가 없는 운영자만 기존 테스트 계정 생성기를 사용하고 같은 API로 로그인한다. */
    protected Browser operator() throws Exception {
        var id = member("OPERATOR");
        var browser = new Browser();
        browser.login(address(id), id.toString(), "OPERATOR");
        return browser;
    }

    /** 한 사람의 요청에만 서버가 발급한 CSRF 값과 로그인 쿠키를 이어서 보낸다. */
    protected final class Browser {
        private final Map<String, Cookie> cookies = new HashMap<>();

        /** 로그인 응답에 담긴 회원과 발급한 쿠키로 식별한 회원이 같은지 확인한다. */
        private void login(String email, String id, String role) throws Exception {
            var login = send(post("/api/v1/auth/login"), Map.of("email", email, "password", PASSWORD), 200);
            assertThat(login.get("id").asString()).isEqualTo(id);
            var me = fetch("/api/v1/auth/me");
            assertThat(me.get("id").asString()).isEqualTo(id);
            assertThat(me.get("role").asString()).isEqualTo(role);
        }

        /** 현재 로그인 쿠키로 화면에 표시할 JSON을 조회한다. */
        JsonNode fetch(String path) throws Exception {
            return exchange(get(path), 200);
        }

        /** 로그인·재발급 전후에 이전 값을 재사용하지 않도록 현재 쿠키로 CSRF 헤더를 준비한다. */
        JsonNode send(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
            var csrf = fetch("/api/v1/auth/csrf");
            request.header(csrf.get("header").asString(), csrf.get("token").asString());
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON)
                        .content(body instanceof String text ? text : json.writeValueAsString(body));
            }
            return exchange(request, expected);
        }

        /** 응답 상태를 검사하고 로그인·재발급에서 받은 쿠키는 이 브라우저에만 반영한다. */
        JsonNode exchange(MockHttpServletRequestBuilder request, int expected) throws Exception {
            if (!cookies.isEmpty()) request.cookie(cookies.values().toArray(Cookie[]::new));
            var result = mvc.perform(request.secure(true)).andReturn();
            var response = result.getResponse();
            var body = json.readTree(response.getContentAsByteArray());
            String error = body == null ? "-" : body.path("code").asString("-");
            assertThat(response.getStatus()).as("%s %s (오류 코드 %s)", result.getRequest().getMethod(),
                    result.getRequest().getRequestURI(), error).isEqualTo(expected);
            for (var cookie : response.getCookies()) {
                if (cookie.getMaxAge() == 0) cookies.remove(cookie.getName());
                else cookies.put(cookie.getName(), cookie);
            }
            return body;
        }
    }
}
