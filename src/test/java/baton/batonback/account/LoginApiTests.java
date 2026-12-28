package baton.batonback.account;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.shared.BusinessException;
import com.jayway.jsonpath.JsonPath;
import baton.batonback.account.application.command.LoginService;
import java.util.UUID;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.http.MediaType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 웹과 앱의 인증 계약 및 기기 기록과 DB가 서로 다른 경우를 검증한다. */
class LoginApiTests extends AuthenticatedApiSupport {

    @Autowired private StringRedisTemplate redis;
    @Autowired private AccessTokens tokens;
    @MockitoSpyBean private LoginStore logins;

    /** 기본 환경에서 비활성인 제공자는 시작과 콜백 모두 사용할 수 없다. */
    @ParameterizedTest
    @ValueSource(strings = {"google", "kakao", "naver"})
    void socialLoginIsUnavailableByDefault(String provider) throws Exception {
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        mvc.perform(post("/api/v1/auth/social/{provider}/start", provider).cookie(csrf.getCookie("__Host-baton-csrf"))
                        .header((String) JsonPath.read(csrf.getContentAsString(), "$.header"),
                                (String) JsonPath.read(csrf.getContentAsString(), "$.token"))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_UNAVAILABLE"));
        mvc.perform(get("/api/v1/auth/social/{provider}/callback", provider))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_UNAVAILABLE"));
    }

    /** 로그인 상태 유지를 선택하면 두 쿠키에 같은 미사용 기한이 설정된다. */
    @Test
    void rememberedWebLoginKeepsBothCookies() throws Exception {
        UUID id = member("INSTRUCTOR");
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        String body = """
                {"email":"%s","password":"%s","rememberMe":true}
                """.formatted(address(id), PASSWORD);
        var response = mvc.perform(post("/api/v1/auth/login")
                        .cookie(csrf.getCookie("__Host-baton-csrf"))
                        .header((String) JsonPath.read(csrf.getContentAsString(), "$.header"),
                                (String) JsonPath.read(csrf.getContentAsString(), "$.token"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn().getResponse();
        int age = response.getCookie("__Host-baton-access").getMaxAge();
        assertThat(age).isBetween(14 * 86400 - 2, 14 * 86400);
        assertThat(response.getCookie("__Host-baton-refresh").getMaxAge()).isEqualTo(age);
    }

    /** 정상 비밀번호를 제출해도 정지 및 탈퇴 후에는 새 기기를 열 수 없다. */
    @Test
    void refusesRestrictedUsersBeforeIssuingTokens() throws Exception {
        UUID id = member("OWNER");
        db.update("update account set status='SUSPENDED' where id=?", id);
        mvc.perform(post("/api/v1/app/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials(id)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
        db.update("update account set status='WITHDRAWN', withdrawn_at=now() where id=?", id);
        mvc.perform(post("/api/v1/app/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials(id)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.refreshToken").doesNotExist());
    }

    /** 서명을 끝내도 기기 기록을 저장하지 못하면 발급 결과를 전달하지 않는다. */
    @Test
    void refusesGrantWhenDeviceStorageFails() throws Exception {
        UUID id = member("OWNER");
        doThrow(new DataAccessResourceFailureException("기기 저장 실패")).when(logins).start(any(), any(), any());
        mvc.perform(post("/api/v1/app/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials(id)))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.accessToken").doesNotExist()).andExpect(jsonPath("$.refreshToken").doesNotExist());
    }

    /** 실제 CSRF 쿠키와 헤더를 함께 보내야 로그인할 수 있다. */
    @Test
    void webRequiresCsrfAndDoesNotExposeTokens() throws Exception {
        UUID id = member("OWNER");
        String json = credentials(id);
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isForbidden());
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn().getResponse();
        String mask = JsonPath.read(csrf.getContentAsString(), "$.token");
        var response = mvc.perform(post("/api/v1/auth/login").cookie(csrf.getCookie("__Host-baton-csrf"))
                        .header((String) JsonPath.read(csrf.getContentAsString(), "$.header"), mask).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.accessToken").doesNotExist()).andReturn().getResponse();
        assertThat(response.getHeaders("Set-Cookie")).hasSize(2)
                .allSatisfy(cookie -> assertThat(cookie).contains("Secure", "HttpOnly", "SameSite=Lax")
                        .doesNotContain("Max-Age", "Domain="));
        var access = response.getCookie("__Host-baton-access");
        mvc.perform(get("/api/v1/auth/me").cookie(access)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + access.getValue()))
                .andExpect(status().isUnauthorized());
    }

    /** 권한 변경과 자격 버전 증가, Redis 유실을 즉시 반영한다. */
    @Test
    void appUsesLiveState() throws Exception {
        UUID id = member("INSTRUCTOR");
        var response = mvc.perform(post("/api/v1/app/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(id))).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getCookies()).isEmpty();
        String token = JsonPath.read(response.getContentAsString(), "$.accessToken");
        String header = "Bearer " + token;
        mvc.perform(get("/api/v1/auth/me").header("Authorization", header))
                .andExpect(jsonPath("$.role").value("INSTRUCTOR"));
        mvc.perform(get("/api/v1/auth/me").header("Authorization", header + "invalid"))
                .andExpect(status().isUnauthorized());
        db.update("update account set status='SUSPENDED' where id=?", id);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", header)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        db.update("update account set status='ACTIVE' where id=?", id);
        String other = bearer(id);
        redis.delete("baton:login:" + tokens.parse(token).sid());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", header)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", other)).andExpect(status().isOk());
        db.update("update auth_identity set credential_version=2 where account_id=?", id);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", other)).andExpect(status().isUnauthorized());
    }

    /** 미인증 회원은 거절하고 연속 실패 한도는 정규화한 이메일에 적용한다. */
    @Test
    void limitsAndVerificationAreEnforced() {
        UUID id = member("OWNER");
        db.update("update auth_identity set verified_at=null where account_id=?", id);
        assertThatThrownBy(() -> service.login(address(id), PASSWORD, Mode.APP))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode().code()).isEqualTo("AUTH_EMAIL_UNVERIFIED"));
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.login(address(id), "incorrect", Mode.APP))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> service.login(" " + address(id), PASSWORD, Mode.APP))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode().status()).isEqualTo(429));
    }

    /** 두 요청 중 하나만 교체하고, 유예 뒤 직전 토큰의 재사용은 그 기기만 종료한다. */
    @Test
    void concurrentRotationAndReplay() throws Exception {
        UUID id = member("OWNER");
        var first = service.login(address(id), PASSWORD, Mode.APP);
        var second = service.login(address(id), PASSWORD, Mode.APP);
        String key = "baton:login:" + tokens.parse(first.access()).sid();
        assertThat(redis.opsForHash().entries(key).values()).doesNotContain(first.refresh());
        var barrier = new CyclicBarrier(2);
        Callable<LoginService.Grant> renew = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                return service.refresh(first.refresh(), true);
            } catch (BusinessException ex) {
                assertThat(ex.errorCode().status()).isEqualTo(401);
                return null;
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(renew);
            var b = pool.submit(renew);
            var successes = Stream.of(a.get(), b.get()).filter(Objects::nonNull).toList();
            assertThat(successes).hasSize(1);
            var current = successes.getFirst();
            assertThat(current.refresh()).isNotEqualTo(first.refresh());
            assertThat(service.verify(current.access(), true).id()).isEqualTo(id);
            redis.opsForHash().put(key, "rotated", "1");
            assertThatThrownBy(() -> service.refresh(first.refresh(), true)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> service.verify(current.access(), true)).isInstanceOf(BusinessException.class);
            assertThat(service.verify(second.access(), true).id()).isEqualTo(id);
        }
    }

    /** 로그아웃 재시도와 이미 지운 기기에서의 갱신 거절을 확인한다. */
    @Test
    void logoutIsImmediateAndIdempotent() throws Exception {
        var grant = service.login(address(member("OWNER")), PASSWORD, Mode.APP);
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/app/auth/logout").header("Authorization", "Bearer " + grant.access()))
                    .andExpect(status().isNoContent());
        }
        assertThatThrownBy(() -> service.refresh(grant.refresh(), true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.verify(grant.access(), true)).isInstanceOf(BusinessException.class);
    }

    /** 테스트에만 쓰는 요청 본문이다. */
    private String credentials(UUID id) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(address(id), PASSWORD);
    }
}
