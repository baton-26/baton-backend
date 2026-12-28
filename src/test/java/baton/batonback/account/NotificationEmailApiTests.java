package baton.batonback.account;

import baton.batonback.account.api.AccountContact;
import baton.batonback.account.application.port.EmailResendLimiter;
import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.account.application.port.VerificationMailPort;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.challenge.ChallengePurpose;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 외부 메일을 가로채고 실제 회원·기기 인증, DB 잠금과 Redis 제한을 검증한다. */
class NotificationEmailApiTests extends SocialApiSupport {

    private static final String API = "/api/v1/accounts/me/notification-email";
    @MockitoBean private VerificationMailPort mail;
    @Autowired private AccountContact contacts;
    @Autowired private EmailResendLimiter limiter;
    @Autowired private StringRedisTemplate redis;

    /** 임시 테스트 회원의 로그인 수단을 바꾸고 소셜 콜백으로 웹 로그인한다. */
    private Cookie login(UUID id) throws Exception {
        db.update("update auth_identity set provider='GOOGLE',provider_subject=?,password_hash=null where account_id=?",
                id.toString(), id);
        return mvc.perform(callback(begin(identity(id.toString(), null, false), false)))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getCookie(ACCESS);
    }

    /** 바톤이 확인할 주소를 직접 지정해 요청한다. */
    private ResultActions request(Cookie cookie, String email) throws Exception {
        return mvc.perform(webPost(API + "/verifications", "{\"email\":\"" + email + "\"}").cookie(cookie));
    }

    /** 외부 전송 없이 커밋된 메일 한 건만 읽는다. */
    private EmailVerificationMail sent() {
        var capture = ArgumentCaptor.forClass(EmailVerificationMail.class);
        verify(mail).sendEmailVerification(capture.capture());
        clearInvocations(mail);
        assertThat(capture.getValue().purpose()).isEqualTo(ChallengePurpose.NOTIFICATION_EMAIL_VERIFY);
        return capture.getValue();
    }

    /** 인증 요청에서 주소를 다시 받지 않는다. */
    private String body(EmailVerificationMail message) {
        return """
                {"challengeId":"%s","token":"%s"}
                """.formatted(message.challengeId(), message.secret().value());
    }

    /** 실제 CSRF 발급과 본인 로그인 쿠키를 함께 사용한다. */
    private ResultActions confirm(Cookie cookie, EmailVerificationMail message) throws Exception {
        return mvc.perform(webPost(API + "/confirm", body(message)).cookie(cookie));
    }

    /** 미등록 주소를 인증해도 다른 회원의 동일 이메일과 통합되거나 로그인 수단이 바뀌지 않는다. */
    @Test
    void verifiesWithoutChangingLoginOrPreferences() throws Exception {
        UUID id = member("INSTRUCTOR");
        db.update("update account set email=null,email_verified_at=null,notify_email=false where id=?", id);
        Cookie cookie = login(id);
        String target = address(member("OWNER"));
        mvc.perform(get(API).cookie(cookie)).andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("GOOGLE")).andExpect(jsonPath("$.verified").value(false));
        request(cookie, target.toUpperCase(java.util.Locale.ROOT)).andExpect(status().isNoContent());
        var link = sent();
        assertThat(link.recipient().value()).isEqualTo(target);
        assertThat(contacts.canReceiveNotice(id)).isFalse();
        confirm(cookie, link).andExpect(status().isNoContent()).andExpect(cookie().doesNotExist(ACCESS))
                .andExpect(cookie().doesNotExist(REFRESH));
        mvc.perform(get(API).cookie(cookie)).andExpect(jsonPath("$.email").value(target))
                .andExpect(jsonPath("$.verified").value(true));
        assertThat(contacts.canReceiveNotice(id)).isTrue();
        assertThat(contacts.canReceiveRecommendation(id)).isFalse();
        assertThat(db.queryForObject("""
                select provider='GOOGLE' and provider_subject=? and password_hash is null and credential_version=1
                from auth_identity where account_id=?
                """, Boolean.class, id.toString(), id)).isTrue();
        assertThat(db.queryForObject("select info_version from account where id=?", Integer.class, id)).isOne();
        confirm(cookie, link).andExpect(status().isBadRequest());
    }

    /** 이전 주소를 유지하고 실제 발급에 성공한 마지막 링크만 수락한다. */
    @Test
    void changesOnlyWithLatestIssuedAddress() throws Exception {
        var id = member("OWNER");
        var cookie = login(id);
        var other = login(member("INSTRUCTOR"));
        var first = address(UUID.randomUUID());
        var next = address(UUID.randomUUID());
        request(cookie, first).andExpect(status().isNoContent());
        var old = sent();
        request(cookie, next).andExpect(status().isNoContent());
        request(other, first).andExpect(status().isNoContent());
        verifyNoInteractions(mail);
        assertThat(db.queryForObject("select invalidated_at is null from auth_challenge where id=?",
                Boolean.class, old.challengeId())).isTrue();
        // 다른 주소에 발급 가능한 다음 분을 재현한다.
        redis.delete("notice:account:" + id);
        request(cookie, next).andExpect(status().isNoContent());
        var current = sent();
        confirm(cookie, old).andExpect(status().isBadRequest());
        confirm(other, current).andExpect(status().isBadRequest());
        mvc.perform(webPost("/api/v1/email-verifications/confirm", body(current)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(API).cookie(cookie)).andExpect(jsonPath("$.email").value(address(id)))
                .andExpect(jsonPath("$.verified").value(true));
        confirm(cookie, current).andExpect(status().isNoContent());
        mvc.perform(get(API).cookie(cookie)).andExpect(jsonPath("$.email").value(next));
    }

    /** 미인증 주소는 만료·변조된 링크로 활성화되지 않는다. */
    @Test
    void rejectsTamperingAndExpiration() throws Exception {
        var id = member("OWNER");
        db.update("update account set email_verified_at=null where id=?", id);
        var cookie = login(id);
        request(cookie, address(id)).andExpect(status().isNoContent());
        var link = sent();
        mvc.perform(webPost(API + "/confirm", body(link).replace(link.secret().value(), "x".repeat(43)))
                .cookie(cookie)).andExpect(status().isBadRequest());
        mvc.perform(webPost(API + "/confirm", body(link).replace("}", ",\"email\":\"a@example.invalid\"}"))
                .cookie(cookie)).andExpect(status().isBadRequest());
        db.update("update auth_challenge set expires_at=now() where id=?", link.challengeId());
        confirm(cookie, link).andExpect(status().isBadRequest());
        assertThat(contacts.canReceiveNotice(id)).isFalse();
    }

    /** 계정과 주소별 24시간 한도를 적용하며 가입 인증 한도는 별개다. */
    @Test
    void limitsBothAccountAndAddressAtomically() {
        var id = UUID.randomUUID();
        var target = new EmailAddress(address(id));
        var now = Instant.now();
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryNotificationEmail(id, target, now.plusSeconds(i * 60L))).isTrue();
        }
        assertThat(limiter.tryNotificationEmail(id, new EmailAddress(address(UUID.randomUUID())),
                now.plusSeconds(300))).isFalse();
        assertThat(limiter.tryNotificationEmail(UUID.randomUUID(), target, now.plusSeconds(300))).isFalse();
        assertThat(limiter.tryAcquire(target, now, true)).isTrue();
        assertThat(limiter.tryNotificationEmail(id, target, now.plusSeconds(86400))).isTrue();
    }

    /** 이메일 회원, 비로그인 요청, CSRF 누락, 잘못된 주소와 회원 지정은 거부한다. */
    @Test
    void protectsOwnSocialAddress() throws Exception {
        String token = bearer(member("OWNER"));
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(get(API).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(webPost(API + "/verifications", "{\"email\":\"a@example.invalid\"}")
                .header("Authorization", token)).andExpect(status().isForbidden());
        var cookie = login(member("OWNER"));
        mvc.perform(post(API + "/verifications").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"a@example.invalid\"}")).andExpect(status().isForbidden());
        request(cookie, "invalid").andExpect(status().isBadRequest());
        mvc.perform(webPost(API + "/verifications", "{\"email\":\"a@example.invalid\",\"accountId\":\"other\"}")
                .cookie(cookie)).andExpect(status().isBadRequest());
        verifyNoInteractions(mail);
    }

    /** 이메일로 가입한 웹 회원이 소셜 탈퇴를 시도해도 기존 계정은 유지된다. */
    @Test
    void rejectsSocialWithdrawalForPasswordLogin() throws Exception {
        var id = member("OWNER");
        var grant = service.login(address(id), PASSWORD, Mode.SESSION);
        var access = new Cookie(ACCESS, grant.access());
        mvc.perform(webPost("/api/v1/accounts/me/withdraw/social/start", "{}").cookie(access))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/me").cookie(access)).andExpect(status().isOk());
    }

    /** 병렬 발급과 소비에서 각 한 건만 성공한다. */
    @Test
    void concurrentRequestsIssueAndConsumeOnce() throws Exception {
        var cookie = login(member("OWNER"));
        String target = address(UUID.randomUUID());
        assertThat(race(() -> request(cookie, target))).containsExactly(204, 204);
        var link = sent();
        assertThat(race(() -> confirm(cookie, link))).containsExactlyInAnyOrder(204, 400);
    }

    /** 같은 시점에 두 웹 요청을 보내 실제 응답 상태를 수집한다. */
    private int[] race(Callable<ResultActions> action) throws Exception {
        var barrier = new CyclicBarrier(2);
        Callable<Integer> call = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return action.call().andReturn().getResponse().getStatus();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(call);
            var second = pool.submit(call);
            return new int[]{first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)};
        }
    }
}
