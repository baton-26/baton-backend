package baton.batonback.account;

import baton.batonback.account.api.AccountContact;
import baton.batonback.account.application.command.TokenSecrets;
import baton.batonback.account.application.command.AccountWithdrawal;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.platform.CurrentUser;
import baton.batonback.account.domain.account.SocialIdentity;
import baton.batonback.account.domain.terms.TermsAcceptanceRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.List;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 소셜 가입, 자동 로그인, PostgreSQL과 Redis의 서로 다른 실패 시점을 검증한다. */
@SpringBootTest(properties = "baton.signup.enabled=true")
class SocialSignUpApiTests extends SocialApiSupport {

    private static final String SIGNUP = "/api/v1/accounts/social";
    private static final String INPUT = """
            {"role":"OWNER","agreedTerms":[{"type":"SERVICE_TERMS","version":"0.1"},
                {"type":"PRIVACY_POLICY","version":"0.1"}]}
            """;
    @Autowired private AccountContact contacts;
    @Autowired private AccountWithdrawal withdrawals;
    @Autowired private AccessTokens tokens;
    @Autowired private StringRedisTemplate redis;
    @MockitoSpyBean private LoginStore logins;
    @MockitoSpyBean private TermsAcceptanceRepository terms;

    /** 동일 제공자 식별자로 재가입하여도 탈퇴한 회원과 약관 이력을 다시 연결하지 않는다. */
    @Test
    void socialRejoinUsesNewMember() throws Exception {
        var verified = identity(UUID.randomUUID().toString(), null, false);
        var original = complete(ticket(verified, false), INPUT);
        var old = accountId(original);
        var claims = tokens.parse(original.getCookie(ACCESS).getValue());
        withdrawals.withdrawSocial(new CurrentUser(old, "OWNER"), claims, verified);
        assertThat(identities(verified.subject())).isZero();
        assertThat(db.queryForObject("select count(*) from terms_acceptance where account_id=?", Integer.class, old))
                .isZero();
        var next = complete(ticket(verified, false), INPUT);
        assertThat(accountId(next)).isNotEqualTo(old);
        assertThat(identities(verified.subject())).isOne();
    }

    /** 소셜 제공자 신원 확인은 마쳤지만 회원 생성 전인 브라우저를 만든다. */
    private Cookie ticket(SocialIdentity identity, boolean remember) throws Exception {
        return mvc.perform(callback(begin(identity, remember))).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-signup"))
                .andReturn().getResponse().getCookie(SOCIAL);
    }

    /** 가입 후 브라우저에 전달되는 값은 현재 회원과 보안 쿠키로 제한된다. */
    private MockHttpServletResponse complete(Cookie ticket, String input) throws Exception {
        return mvc.perform(webPost(SIGNUP, input).cookie(ticket))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.refreshToken").doesNotExist()).andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.providerSubject").doesNotExist()).andReturn().getResponse();
    }

    /** 생성한 회원 ID를 응답에서 읽는다. */
    private UUID accountId(MockHttpServletResponse response) throws Exception {
        return UUID.fromString(JsonPath.read(response.getContentAsString(), "$.id"));
    }

    /** 인증을 다시 시도할 때 사용할 식별자가 실제로 한 번만 저장되는지 집계한다. */
    private int identities(String subject) {
        return db.queryForObject("select count(*) from auth_identity where provider='GOOGLE' and provider_subject=?",
                Integer.class, subject);
    }

    /** 이메일을 주지 않아도 강사로 가입하고 기존 보호 요청과 재발급, 로그아웃을 사용할 수 있다. */
    @Test
    void signupWithoutEmailAndUseWebLogin() throws Exception {
        var identity = identity(UUID.randomUUID().toString(), null, false);
        var ticket = ticket(identity, false);
        var result = complete(ticket, INPUT.replace("OWNER", "INSTRUCTOR"));
        UUID id = accountId(result);
        assertThat(result.getCookie(SOCIAL).getMaxAge()).isZero();
        assertThat(result.getCookie(ACCESS).getMaxAge()).isNegative();
        assertThat(contacts.canReceiveNotice(id)).isFalse();
        assertThat(db.queryForObject("""
                select count(*) from account a join auth_identity i on i.account_id=a.id
                where a.id=? and a.email is null and a.email_verified_at is null and i.provider='GOOGLE'
                and i.password_hash is null and i.verified_at is not null and i.provider_subject=?
                """, Integer.class, id, identity.subject())).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from terms_acceptance where account_id=?", Integer.class, id))
                .isEqualTo(2);
        assertThat(db.queryForObject("select count(*) from auth_challenge where account_id=?", Integer.class, id))
                .isZero();
        mvc.perform(get("/api/v1/auth/me").cookie(result.getCookie(ACCESS)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("INSTRUCTOR"));
        var renewed = mvc.perform(webPost("/api/v1/auth/refresh", "{}").cookie(result.getCookie(REFRESH)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString())).andReturn().getResponse();
        mvc.perform(webPost("/api/v1/auth/logout", "{}").cookie(renewed.getCookie(ACCESS)))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/auth/me").cookie(renewed.getCookie(ACCESS))).andExpect(status().isUnauthorized());
        mvc.perform(webPost(SIGNUP, INPUT).cookie(ticket)).andExpect(status().isBadRequest());
    }

    /** 동일한 이메일로 별도 가입해도 기존 로그인과 비밀번호 실패 횟수를 건드리지 않는다. */
    @Test
    void matchingEmailCreatesSeparateAccountWithVerifiedNotifications() throws Exception {
        var original = member("OWNER");
        String email = address(original);
        String key = "baton:fail:" + TokenSecrets.digest(email);
        redis.opsForValue().set(key, "3", java.time.Duration.ofMinutes(1));
        var ticket = ticket(identity(UUID.randomUUID().toString(), email, true), true);
        String input = INPUT.replace("]}", ",{\"type\":\"MARKETING_EMAIL\",\"version\":\"0.1\"}]}");
        var result = complete(ticket, input);
        UUID id = accountId(result);
        assertThat(id).isNotEqualTo(original);
        assertThat(redis.opsForValue().get(key)).isEqualTo("3");
        assertThat(contacts.canReceiveRecommendation(id)).isTrue();
        assertThat(result.getCookie(REFRESH).getMaxAge()).isPositive();
        assertThat(db.queryForObject("select count(*) from terms_acceptance where account_id=?", Integer.class, id))
                .isEqualTo(3);
        assertThat(service.login(email, PASSWORD, LoginStore.Mode.APP).user().id()).isEqualTo(original);
    }

    /** 역할이나 약관을 고쳐 다시 제출할 수 있지만 요청자가 신원을 주입할 수 없다. */
    @Test
    void validatesInputBeforeConsumingTicket() throws Exception {
        var identity = identity(UUID.randomUUID().toString(), "pending@example.invalid", false);
        var ticket = ticket(identity, false);
        mvc.perform(post(SIGNUP).cookie(ticket).contentType(MediaType.APPLICATION_JSON).content(INPUT))
                .andExpect(status().isForbidden());
        for (String invalid : List.of(INPUT.replace("OWNER", "OPERATOR"), INPUT.replace("0.1", "0.0"),
                INPUT.replace("PRIVACY_POLICY", "MARKETING_EMAIL"), INPUT.replace("OWNER", "OWNER\",\"emailVerified\":true,\"provider\":\"NAVER"))) {
            mvc.perform(webPost(SIGNUP, invalid).cookie(ticket)).andExpect(status().isBadRequest());
        }
        assertThat(identities(identity.subject())).isZero();
        UUID id = accountId(complete(ticket, INPUT));
        assertThat(contacts.canReceiveNotice(id)).isFalse();
        assertThat(contacts.canReceiveRecommendation(id)).isFalse();
        assertThat(contacts.canReceiveInterviewChange(id)).isFalse();
        mvc.perform(get("/api/v1/auth/me").cookie(ticket)).andExpect(status().isUnauthorized());
    }

    /** 만료·분실·조작한 쿠키로는 계정을 생성하지 않는다. */
    @Test
    void expiredAndUnknownTicketsCannotCreateAccounts() throws Exception {
        var identity = identity(UUID.randomUUID().toString(), null, false);
        var ticket = ticket(identity, false);
        redis.delete("baton:social:signup:" + TokenSecrets.digest(ticket.getValue()));
        mvc.perform(webPost(SIGNUP, INPUT)).andExpect(status().isBadRequest());
        mvc.perform(webPost(SIGNUP, INPUT).cookie(new Cookie(SOCIAL, "A".repeat(43)))).andExpect(status().isBadRequest());
        mvc.perform(webPost(SIGNUP, INPUT).cookie(ticket)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        assertThat(identities(identity.subject())).isZero();
    }

    /** Redis 한 건을 두 번 쓰는 경우와 별도 인증 두 건이 같은 DB 제약에 경합하는 경우를 구분한다. */
    @Test
    void concurrentSignupsCreateOneMemberAndOneSetOfTerms() throws Exception {
        for (boolean same : List.of(true, false)) {
            String email = address(UUID.randomUUID());
            var identity = identity(UUID.randomUUID().toString(), email, true);
            var first = ticket(identity, false);
            var second = same ? first : ticket(identity, false);
            var barrier = new CyclicBarrier(2);
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var a = pool.submit(signUp(first, barrier));
                var b = pool.submit(signUp(second, barrier));
                assertThat(List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS)))
                        .containsExactlyInAnyOrder(201, same ? 400 : 409);
            }
            assertThat(identities(identity.subject())).isEqualTo(1);
            assertThat(db.queryForObject("select count(*) from account where email=?", Integer.class, email)).isEqualTo(1);
            assertThat(db.queryForObject("""
                    select count(*) from terms_acceptance t join account a on a.id=t.account_id where a.email=?
                    """, Integer.class, email)).isEqualTo(2);
        }
    }

    /** CSRF 준비가 끝난 시점을 맞춰 서로 다른 요청을 보낸다. */
    private Callable<Integer> signUp(Cookie ticket, CyclicBarrier barrier) {
        return () -> {
            var request = webPost(SIGNUP, INPUT).cookie(ticket);
            barrier.await(5, TimeUnit.SECONDS);
            return mvc.perform(request).andReturn().getResponse().getStatus();
        };
    }

    /** 약관 저장이 실패하면 앞서 저장한 회원과 로그인 수단도 함께 취소한다. */
    @Test
    void rollbackBeforeIssuingTokens() throws Exception {
        var identity = identity(UUID.randomUUID().toString(), address(UUID.randomUUID()), true);
        var ticket = ticket(identity, false);
        doThrow(new DataAccessResourceFailureException("약관 저장 실패")).when(terms).addAll(any());
        mvc.perform(webPost(SIGNUP, INPUT).cookie(ticket)).andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist("Set-Cookie"));
        assertThat(identities(identity.subject())).isZero();
        assertThat(db.queryForObject("select count(*) from account where email=?", Integer.class, identity.email().value()))
                .isZero();
        verify(logins, never()).start(any(), any(), any());
    }

    /** DB 커밋 뒤 로그인 기록 생성만 실패하면 재인증으로 기존 회원에 진입한다. */
    @Test
    void committedSignupSurvivesRedisFailure() throws Exception {
        var identity = identity(UUID.randomUUID().toString(), null, false);
        var ticket = ticket(identity, false);
        doThrow(new DataAccessResourceFailureException("기기 저장 실패")).doCallRealMethod()
                .when(logins).start(any(), any(), any());
        mvc.perform(webPost(SIGNUP, INPUT).cookie(ticket)).andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist("Set-Cookie")).andExpect(jsonPath("$.accessToken").doesNotExist());
        assertThat(identities(identity.subject())).isEqualTo(1);
        mvc.perform(callback(begin(identity, true))).andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-login"));
        assertThat(identities(identity.subject())).isEqualTo(1);
    }
}
