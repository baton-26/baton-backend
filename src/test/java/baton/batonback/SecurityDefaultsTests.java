package baton.batonback;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 서버를 띄워 보안 기본 설정이 요청에 어떻게 답하는지 검사한다.
 *
 * <p>서버가 요청을 오류 주소로 다시 넘기는 동작은 실제 서버에서만 일어나므로 HTTP로 직접 호출한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(DataStoreTestConfiguration.class)
class SecurityDefaultsTests {

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    /**
     * 로그인하지 않은 API 요청은 401과 공통 오류 형식으로 답한다.
     *
     * <p>배포 검사({@code infra/scripts/deploy.sh}의 {@code probe})가 이 응답의 상태 코드,
     * {@code code}, {@code instance}를 대조한다. 이 검사를 바꾸면 배포 검사도 함께 바꾼다.
     */
    @Test
    void unauthenticatedApiRequestGetsLoginRequired() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/infrastructure-check")
                .header("Accept", "application/json")
                .GET());

        assertThat(response.statusCode()).isEqualTo(401);
        DocumentContext body = JsonPath.parse(response.body());
        assertThat(body.read("$.status", Integer.class)).isEqualTo(401);
        assertThat(body.read("$.code", String.class)).isEqualTo("AUTH_LOGIN_REQUIRED");
        assertThat(body.read("$.instance", String.class)).isEqualTo("/api/v1/infrastructure-check");
    }

    /**
     * 브라우저가 주소를 직접 열어도 로그인 화면으로 보내지 않고 같은 JSON 오류로 답하며,
     * 로그인 상태를 서버 세션에 두지 않으므로 세션 쿠키를 만들지 않는다.
     */
    @Test
    void browserRequestGetsJsonErrorWithoutSession() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/infrastructure-check")
                .header("Accept", "text/html")
                .GET());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(JsonPath.parse(response.body()).read("$.code", String.class)).isEqualTo("AUTH_LOGIN_REQUIRED");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    }

    /** 값을 바꾸는 요청도 로그인하지 않았으면 401로 답한다. */
    @Test
    void unauthenticatedWriteRequestGetsLoginRequired() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/infrastructure-check")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(JsonPath.parse(response.body()).read("$.code", String.class)).isEqualTo("AUTH_LOGIN_REQUIRED");
    }

    /** 컨테이너의 상태 검사가 쓰는 주소만 로그인 없이 열려 있고, 다른 관리 주소는 닫혀 있다. */
    @Test
    void onlyHealthCheckIsOpen() throws Exception {
        assertThat(send(request("/actuator/health").GET()).statusCode()).isEqualTo(200);
        assertThat(send(request("/actuator").GET()).statusCode()).isEqualTo(401);
        assertThat(send(request("/actuator/env").GET()).statusCode()).isEqualTo(401);
    }

    /**
     * 보안 필터가 형식이 수상한 주소를 거부하면, 서버가 넘긴 400을 401로 바꾸지 않고 공통 오류 형식으로 답한다.
     *
     * <p>주소의 세미콜론은 Spring Security가 기본으로 거부한다.
     */
    @Test
    void rejectedRequestKeepsItsStatus() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/samples;probe").GET());

        assertThat(response.statusCode()).isEqualTo(400);
        DocumentContext body = JsonPath.parse(response.body());
        assertThat(body.read("$.code", String.class)).isEqualTo("REQUEST_INVALID");
        assertThat(body.read("$.instance", String.class)).isEqualTo("/api/v1/samples;probe");
    }

    /** 오류 주소를 밖에서 직접 호출하면 다른 주소와 똑같이 로그인을 요구한다. */
    @Test
    void errorPathCannotBeCalledDirectly() throws Exception {
        assertThat(send(request("/error").GET()).statusCode()).isEqualTo(401);
    }

    /** Spring Boot가 임시 계정을 만들지 않는다. 만들면 그 비밀번호가 로그에 남는다. */
    @Test
    void noDefaultAccountIsCreated() {
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
    }

    /**
     * 테스트 서버의 주소로 요청을 만든다.
     *
     * @param path 요청할 경로
     * @return 메서드를 정하기 전의 요청
     */
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    /**
     * 요청을 보내고 본문을 문자열로 받는다.
     *
     * @param request 보낼 요청
     * @return 상태 코드, 헤더, 본문
     * @throws Exception 서버에 닿지 못한 경우
     */
    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
