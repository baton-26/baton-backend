package baton.batonback.account;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.shared.BusinessException;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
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

    /** 테스트에만 쓰는 요청 본문이다. */
    private String credentials(UUID id) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(address(id), PASSWORD);
    }
}
