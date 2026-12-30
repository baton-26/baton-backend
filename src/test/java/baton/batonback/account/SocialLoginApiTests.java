package baton.batonback.account;

import baton.batonback.account.application.command.TokenSecrets;
import baton.batonback.account.application.port.SocialFlowStore;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 제공자의 신원을 회원으로 연결할 때의 위조, 중복, 제재, 임시 저장 장애를 검증한다. */
@SpringBootTest(properties = "baton.signup.enabled=true")
class SocialLoginApiTests extends SocialApiSupport {

    @Autowired private StringRedisTemplate redis;
    @MockitoSpyBean private SocialFlowStore flows;

    /** 실패하면 쿠키를 변경하거나 오류 원문을 전달하지 않고 고정된 화면으로만 이동한다. */
    private void expectBrowserFailure(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-error&reason=failed"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().doesNotExist("Set-Cookie")).andExpect(content().string(""));
    }

    /** 로그인하지 않은 상태에서도 CSRF 확인을 거치며 허용한 경로만 열린다. */
    @Test
    void startIsProtectedAndCallbacksAreExplicit() throws Exception {
        mvc.perform(post(ROOT + "google/start").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(webPost(ROOT + "google/start", "{\"returnTo\":\"https://outside.invalid\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(webPost(ROOT + "naver/start", "{}").header("Sec-Fetch-Mode", "navigate"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_UNAVAILABLE"))
                .andExpect(header().doesNotExist("Location"));
        expectBrowserFailure(get(ROOT + "naver/callback").header("Sec-Fetch-Mode", "navigate"));
        mvc.perform(get(ROOT + "google/other")).andExpect(status().isUnauthorized());
        mvc.perform(get(ROOT + "email/callback")).andExpect(status().isUnauthorized());
    }

    /** 타 브라우저와 잘못된 경로의 요청은 정상 브라우저의 일회성 값을 소비하지 않는다. */
    @Test
    void callbackBindsProviderAndBrowserAndRotatesTheCookie() throws Exception {
        var first = begin(identity("first", null, false), false);
        var other = begin(identity("other", null, false), false);
        mvc.perform(callback(new Attempt(other.browser(), first.state(), first.code())))
                .andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "kakao/callback").cookie(first.browser()).param("state", first.state())
                        .param("code", first.code())).andExpect(status().isNotFound());
        mvc.perform(callback(first).param("state", other.state())).andExpect(status().isBadRequest());
        var response = mvc.perform(callback(first))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-signup"))
                .andExpect(header().string("Referrer-Policy", "no-referrer")).andReturn().getResponse();
        var ticket = response.getCookie(SOCIAL);
        assertThat(ticket.getValue()).isNotEqualTo(first.browser().getValue());
        assertThat(ticket.getMaxAge()).isEqualTo(600);
        assertThat(response.getHeaders("Set-Cookie")).singleElement().asString()
                .contains("HttpOnly", "Secure", "SameSite=Lax").doesNotContain(first.code(), first.state());
        String key = "baton:social:signup:" + TokenSecrets.digest(ticket.getValue());
        assertThat(redis.getExpire(key)).isBetween(590L, 600L);
        mvc.perform(get("/api/v1/auth/me").cookie(ticket)).andExpect(status().isUnauthorized());
        mvc.perform(callback(first)).andExpect(status().isBadRequest());
    }

    /** 다른 탭의 낡은 복귀나 중복된 값은 취소로 믿지 않고 새 탭의 로그인 시도를 보존한다. */
    @Test
    void invalidBrowserCallbackLeavesTheCurrentAttemptIntact() throws Exception {
        var old = begin(identity("old", null, false), false);
        var current = begin(identity("current", null, false), false);
        expectBrowserFailure(get(ROOT + "google/callback").cookie(current.browser()).accept(MediaType.TEXT_HTML)
                .param("state", old.state()).param("error", "access_denied"));
        expectBrowserFailure(callback(current).param("state", old.state())
                .accept("text/html,application/xhtml+xml,*/*;q=0.8"));
        mvc.perform(callback(current).header("Sec-Fetch-Mode", "navigate"))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-signup"));
    }

    /** 인증 코드와 취소 사유가 함께 오면 정상 취소도 로그인도 아니다. */
    @Test
    void conflictingBrowserResultDoesNotSignInOrClaimCancellation() throws Exception {
        var attempt = begin(identity("conflict", null, false), false);
        expectBrowserFailure(callback(attempt).param("error", "access_denied").accept(MediaType.TEXT_HTML));
    }

    /** 화면 이동이 아닌 API 요청에서는 기존 오류 코드와 상태를 그대로 받는다. */
    @Test
    void programmaticCallbacksKeepProblemDetails() throws Exception {
        for (var accept : new String[]{"application/json", "*/*", "text/html;q=0,application/problem+json"}) {
            mvc.perform(get(ROOT + "google/callback").accept(accept))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"))
                    .andExpect(header().doesNotExist("Location"));
        }
        mvc.perform(get(ROOT + "google/callback").header("Sec-Fetch-Mode", "cors")
                        .accept(MediaType.TEXT_HTML, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"))
                .andExpect(header().doesNotExist("Location"));
    }

    /** 올바른 state여도 동의 취소나 다른 제공자의 신원을 받으면 로그인하지 않는다. */
    @Test
    void cancellationAndProviderMismatchFailClosed() throws Exception {
        var attempt = begin(identity("cancel", null, false), true);
        mvc.perform(get(ROOT + "google/callback").cookie(attempt.browser())
                        .param("state", attempt.state()).param("error", "access_denied"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AUTH_SOCIAL_CANCELLED"));
        mvc.perform(callback(attempt)).andExpect(status().isBadRequest());
        var wrong = begin(new SocialIdentity(AuthProvider.KAKAO, "wrong", null, false), false);
        mvc.perform(callback(wrong)).andExpect(status().isBadRequest()).andExpect(header().doesNotExist("Set-Cookie"));
    }

    /** 같은 인가 요청은 코드가 서로 달라도 한 번만 처리한다. */
    @Test
    void onlyOneConcurrentCallbackWins() throws Exception {
        var first = begin(identity("one", null, false), false);
        var other = begin(identity("two", null, false), false);
        var second = new Attempt(first.browser(), first.state(), other.code());
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(finish(first, barrier));
            var b = pool.submit(finish(second, barrier));
            assertThat(java.util.List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(303, 400);
        }
    }

    /** 두 콜백을 동시에 보낸다. */
    private Callable<Integer> finish(Attempt attempt, CyclicBarrier barrier) {
        return () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return mvc.perform(callback(attempt)).andReturn().getResponse().getStatus();
        };
    }

    /** 임시 정보 만료와 저장소 장애를 구분하고 둘 다 토큰 없이 응답한다. */
    @Test
    void expiryAndRedisOutageRejectLogin() throws Exception {
        var expired = begin(identity("expired", null, false), false);
        String key = "baton:social:request:" + TokenSecrets.digest("GOOGLE." + expired.state()
                + "." + expired.browser().getValue());
        redis.expire(key, Duration.ZERO);
        expectBrowserFailure(callback(expired).accept(MediaType.TEXT_HTML));
        mvc.perform(callback(expired)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        var attempt = begin(identity("redis", null, false), true);
        doThrow(new DataAccessResourceFailureException("접속 실패")).when(flows).consumeRequest(any());
        expectBrowserFailure(callback(attempt).accept(MediaType.TEXT_HTML));
        mvc.perform(callback(attempt)).andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    /** 로그인 번호가 같으면 이메일 변경과 무관하게 기존 회원으로 찾고 이용 제한도 그대로 적용한다. */
    @Test
    void memberLoginUsesSubjectAndHonorsRestrictions() throws Exception {
        UUID id = member("OWNER");
        String subject = UUID.randomUUID().toString();
        db.update("update auth_identity set provider='GOOGLE', provider_subject=?, password_hash=null where account_id=?",
                subject, id);
        var principal = identity(subject, "new@example.invalid", true);
        String failures = "baton:fail:" + TokenSecrets.digest(address(id));
        redis.opsForValue().set(failures, "4", Duration.ofMinutes(1));
        var response = mvc.perform(callback(begin(principal, true))).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-login")).andReturn().getResponse();
        assertThat(response.getCookie(ACCESS).getMaxAge()).isPositive();
        assertThat(response.getCookie(SOCIAL).getMaxAge()).isZero();
        mvc.perform(get("/api/v1/auth/me").cookie(response.getCookie(ACCESS)))
                .andExpect(jsonPath("$.id").value(id.toString()));
        assertThat(redis.opsForValue().get(failures)).isEqualTo("4");
        db.update("update account set status='SUSPENDED' where id=?", id);
        expectBrowserFailure(callback(begin(principal, false)).accept(MediaType.TEXT_HTML));
        mvc.perform(callback(begin(principal, false))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED")).andExpect(header().doesNotExist("Set-Cookie"));
        db.update("update account set status='WITHDRAWN', withdrawn_at=now() where id=?", id);
        mvc.perform(callback(begin(principal, false))).andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }
}
