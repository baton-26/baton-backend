package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.command.TokenSecrets;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 제공자별 실제 ID 토큰 검증과 기존 탈퇴 트랜잭션을 거친다. 외부 해제 요청은 가로챈다. */
abstract class OidcWithdrawalSupport extends OidcLoginApiSupport {

    private static final String API = "/api/v1/accounts/me/withdraw/social";
    private static final String YES = "{\"confirmed\":true}";
    @MockitoBean(enforceOverride = true) private SocialDisconnect disconnect;
    @Autowired private AccessTokens tokens;
    @Autowired private LoginStore devices;
    @Autowired private StringRedisTemplate redis;

    /** 각 제공자의 가입·로그인과 동일한 모의 서버를 쓴다. */
    OidcWithdrawalSupport(LocalOidcProvider provider) {
        super(provider);
    }

    /** 테스트 컨테이너 안에서만 본인 확인을 마친 소셜 회원을 만든다. */
    private UUID socialMember() {
        var id = member("INSTRUCTOR");
        db.update("update auth_identity set provider=?,provider_subject=?,password_hash=null where account_id=?",
                provider.name.toUpperCase(Locale.ROOT), id.toString(), id);
        return id;
    }

    /** 실제 웹 로그인으로 기기별 접근 쿠키를 발급한다. */
    private Cookie login(UUID id) throws Exception {
        var attempt = begin();
        return mvc.perform(callback(attempt, claims(attempt, id.toString()), provider.key))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getCookie(ACCESS);
    }

    /** 탈퇴가 요구하는 제공자 화면과 검증값을 확인한다. */
    private Attempt start(Cookie access) throws Exception {
        var result = mvc.perform(post(API + "/start").with(csrf()).cookie(access)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        String url = JsonPath.read(result.getContentAsString(), "$.authorizationUrl");
        var query = UriComponentsBuilder.fromUriString(url).build().getQueryParams();
        assertThat(URLDecoder.decode(query.getFirst("prompt"), StandardCharsets.UTF_8))
                .isEqualTo(provider.name.equals("google") ? "select_account consent" : "login");
        assertThat(query.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(query.getFirst("nonce")).isNotBlank();
        return new Attempt(result.getCookie(SOCIAL), query.getFirst("state"),
                query.getFirst("nonce"), query.getFirst("code_challenge"));
    }

    /** GET 콜백에서는 로그인·가입이나 탈퇴가 일어나지 않는다. */
    private Cookie pending(Attempt attempt, String subject) throws Exception {
        int before = provider.exchanges.get();
        var result = mvc.perform(callback(attempt, claims(attempt, subject), provider.key))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-withdrawal"))
                .andExpect(cookie().doesNotExist(ACCESS))
                .andExpect(cookie().maxAge(SOCIAL, 60)).andExpect(cookie().httpOnly(SOCIAL, true))
                .andExpect(cookie().secure(SOCIAL, true)).andReturn().getResponse();
        assertThat(provider.exchanges.get()).isEqualTo(before);
        return result.getCookie(SOCIAL);
    }

    /** 본인 확인에 쓴 기기와 최종 확인용 임시 쿠키를 함께 보낸다. */
    private ResultActions confirm(Cookie access, Cookie ticket, String body) throws Exception {
        return mvc.perform(post(API + "/confirm").cookie(access, ticket).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 운영자 감사 이력이 중복으로 남지 않는지 확인한다. */
    private int auditCount(UUID id) {
        return db.queryForObject("select count(*) from audit_event where actor_id=? and action='WITHDRAW'",
                Integer.class, id);
    }

    /** 같은 계정과 기기의 최종 확인만 허용하고 DB 커밋·기기 삭제 뒤에 연결을 끊는다. */
    @Test
    void withdrawsOnceAfterSocialProof() throws Exception {
        UUID id = socialMember();
        Cookie access = login(id);
        Cookie other = login(id);
        var sid = tokens.parse(access.getValue()).sid();
        var request = start(access);
        var ticket = pending(request, id.toString());
        assertThat(auditCount(id)).isZero();
        var identity = new SocialIdentity(AuthProvider.valueOf(
                provider.name.toUpperCase(Locale.ROOT)), id.toString(), null, false);
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(auditCount(id)).isOne();
            assertThat(devices.find(sid)).isNull();
            return null;
        }).when(disconnect).disconnect(any(), eq(identity), eq("local"));

        confirm(access, ticket, YES).andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value(provider.name.toUpperCase(Locale.ROOT)))
                .andExpect(jsonPath("$.disconnected").value(true))
                .andExpect(cookie().maxAge(ACCESS, 0)).andExpect(cookie().maxAge("__Host-baton-refresh", 0))
                .andExpect(cookie().maxAge(SOCIAL, 0));
        checkProof(request);
        verify(disconnect).disconnect(any(), eq(identity), eq("local"));
        mvc.perform(get("/api/v1/auth/me").cookie(other)).andExpect(status().isUnauthorized());
        confirm(access, ticket, YES).andExpect(status().isUnauthorized());
        assertThat(auditCount(id)).isOne();
    }

    /** 다른 기기·회원, 단순 로그인 쿠키, 가입 대기와 탈퇴 대기를 섞어 쓸 수 없다. */
    @Test
    void isolatesDeviceMemberAndPurpose() throws Exception {
        var id = socialMember();
        var access = login(id);
        var second = login(id);
        var stranger = login(socialMember());
        var other = begin();
        var signup = ticket(other, claims(other, "new-user"));
        confirm(access, signup, YES).andExpect(status().isBadRequest());
        var request = start(access);
        confirm(access, request.browser(), YES).andExpect(status().isBadRequest());
        var pending = pending(request, id.toString());
        int before = provider.exchanges.get();
        confirm(second, pending, YES).andExpect(status().isBadRequest());
        confirm(stranger, pending, YES).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/accounts/social").with(csrf()).cookie(pending)
                .contentType(MediaType.APPLICATION_JSON).content(SIGNUP)).andExpect(status().isBadRequest());
        assertThat(provider.exchanges.get()).isEqualTo(before);
        verifyNoInteractions(disconnect);
        confirm(access, pending, YES).andExpect(status().isOk());
    }

    /** 다른 소셜 계정으로 응답해도 로그인 계정을 바꾸거나 자동으로 가입시키지 않는다. */
    @Test
    void rejectsAnotherSubjectAndReuse() throws Exception {
        var id = socialMember();
        var access = login(id);
        var request = start(access);
        var ticket = pending(request, UUID.randomUUID().toString());
        int before = provider.exchanges.get();
        confirm(access, ticket, YES).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_SOCIAL_INVALID"));
        confirm(access, ticket, YES).andExpect(status().isBadRequest());
        assertThat(provider.exchanges.get()).isEqualTo(before + 1);
        mvc.perform(get("/api/v1/auth/me").cookie(access)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
        assertThat(auditCount(id)).isZero();
        verifyNoInteractions(disconnect);
    }

    /** 브라우저에서 탈퇴 재인증을 취소해도 기존 로그인은 유지하고 확인 쿠키는 만들지 않는다. */
    @Test
    void browserWithdrawalCancellationKeepsTheCurrentLogin() throws Exception {
        var id = socialMember();
        var access = login(id);
        var attempt = start(access);
        int before = provider.exchanges.get();
        mvc.perform(get(root + "/callback").cookie(access, attempt.browser()).accept(MediaType.TEXT_HTML)
                        .param("state", attempt.state()).param("error", "access_denied"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-error&reason=cancelled"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(get("/api/v1/auth/me").cookie(access)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
        assertThat(provider.exchanges.get()).isEqualTo(before);
        assertThat(auditCount(id)).isZero();
        verifyNoInteractions(disconnect);
    }

    /** 취소·잘못된 state·만료된 확인 요청은 코드 교환 전 거절한다. */
    @Test
    void rejectsCancelledAndExpiredWithdrawal() throws Exception {
        UUID id = socialMember();
        var access = login(id);
        var first = start(access);
        int before = provider.exchanges.get();
        mvc.perform(get(root + "/callback").cookie(first.browser()).param("state", "x".repeat(43))
                .param("code", "bad")).andExpect(status().isBadRequest());
        mvc.perform(get(root + "/callback").cookie(first.browser()).param("state", first.state())
                .param("error", "access_denied")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_SOCIAL_CANCELLED"));
        mvc.perform(callback(first, claims(first, id.toString()), provider.key)).andExpect(status().isBadRequest());
        var ticket = pending(start(access), id.toString());
        var binding = TokenSecrets.digest(id + "." + tokens.parse(access.getValue()).sid());
        var key = "baton:social:withdraw:" + TokenSecrets.digest(binding + "." + ticket.getValue());
        assertThat(redis.getExpire(key)).isBetween(1L, 60L);
        redis.delete(key);
        confirm(access, ticket, YES).andExpect(status().isBadRequest());
        assertThat(provider.exchanges.get()).isEqualTo(before);
        assertThat(auditCount(id)).isZero();
        verifyNoInteractions(disconnect);
    }

    /** 웹 CSRF와 명시적 확인을 생략하거나 다른 회원을 지정할 수 없다. */
    @Test
    void requiresExplicitWebConfirmation() throws Exception {
        var id = socialMember();
        var access = login(id);
        mvc.perform(post(API + "/start").cookie(access)).andExpect(status().isForbidden());
        mvc.perform(post(API + "/start").with(csrf()).cookie(access)
                .contentType(MediaType.APPLICATION_JSON).content("{\"provider\":\"google\"}"))
                .andExpect(status().isBadRequest());
        var ticket = pending(start(access), id.toString());
        mvc.perform(post(API + "/confirm").cookie(access, ticket).contentType(MediaType.APPLICATION_JSON)
                .content(YES)).andExpect(status().isForbidden());
        for (String input : new String[]{"{}", "{\"confirmed\":false}", "{\"confirmed\":\"true\"}",
                "{\"confirmed\":true,\"accountId\":\"unexpected\"}"}) {
            confirm(access, ticket, input).andExpect(status().isBadRequest());
        }
        assertThat(auditCount(id)).isZero();
        verifyNoInteractions(disconnect);
    }

    /** 기기 로그아웃 또는 정지 이후에는 콜백을 마쳤어도 탈퇴와 연결 해제를 진행하지 않는다. */
    @Test
    void rejectsRevokedOrSuspendedDeviceBeforeExchange() throws Exception {
        UUID id = socialMember();
        var access = login(id);
        var other = login(id);
        var pending = pending(start(access), id.toString());
        var second = pending(start(other), id.toString());
        int before = provider.exchanges.get();
        devices.end(tokens.parse(access.getValue()).sid());
        confirm(access, pending, YES).andExpect(status().isUnauthorized());
        db.update("update account set status='SUSPENDED' where id=?", id);
        confirm(other, second, YES).andExpect(status().isForbidden());
        assertThat(provider.exchanges.get()).isEqualTo(before);
        assertThat(auditCount(id)).isZero();
        verifyNoInteractions(disconnect);
    }

    /** 이번 요청과 다른 nonce가 담긴 정상 서명도 재인증으로 인정하지 않는다. */
    @Test
    void requiresFreshIdentityToken() throws Exception {
        var id = socialMember();
        var access = login(id);
        var request = start(access);
        var claim = claims(request, id.toString()).claim("nonce", "another-flow");
        var ticket = mvc.perform(callback(request, claim, provider.key)).andExpect(status().isSeeOther())
                .andReturn().getResponse().getCookie(SOCIAL);
        confirm(access, ticket, YES).andExpect(status().isBadRequest());
        verifyNoInteractions(disconnect);
        assertThat(auditCount(id)).isZero();
    }

    /** 외부 연결 해제만 실패해도 탈퇴와 감사 기록은 확정되며 응답에 원문이 노출되지 않는다. */
    @Test
    void preservesWithdrawalWhenUnlinkFails() throws Exception {
        var id = socialMember();
        var access = login(id);
        var ticket = pending(start(access), id.toString());
        doThrow(new IllegalStateException("local-only")).when(disconnect).disconnect(any(), any(), any());
        var response = confirm(access, ticket, YES).andExpect(status().isOk())
                .andExpect(jsonPath("$.disconnected").value(false)).andReturn().getResponse();
        assertThat(response.getContentAsString()).doesNotContain("local-only", "token", id.toString());
        assertThat(auditCount(id)).isOne();
        mvc.perform(get("/api/v1/auth/me").cookie(access)).andExpect(status().isUnauthorized());
    }
}
