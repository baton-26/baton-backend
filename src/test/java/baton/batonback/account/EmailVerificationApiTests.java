package baton.batonback.account;

import baton.batonback.DataStoreTestConfiguration;
import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.VerificationMailPort;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.challenge.OneTimeSecret;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입부터 링크 소비까지 실제 PostgreSQL과 Redis로 검증한다. 메일은 테스트 안에서만 받는다. */
@SpringBootTest(properties = "baton.signup.enabled=true")
@AutoConfigureMockMvc
@Import(DataStoreTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class EmailVerificationApiTests {

    private static final String CONFIRM = "/api/v1/email-verifications/confirm";
    private static final String RESEND = "/api/v1/email-verifications/resend";
    private static final Instant NOW = Instant.parse("2026-12-18T15:00:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private VerificationMailPort mailPort;

    @MockitoSpyBean
    private AccountRepository accounts;

    @MockitoSpyBean
    private StringRedisTemplate redis;

    private final String email = UUID.randomUUID() + "@example.com";
    private final Queue<EmailVerificationMail> outbox = new ConcurrentLinkedQueue<>();

    /** 실제로 기다리지 않고 시간을 이동하고, 커밋 뒤 발송 요청만 모은다. */
    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        doAnswer(call -> {
            outbox.add(call.getArgument(0));
            return null;
        }).when(mailPort).sendEmailVerification(any());
    }

    /** 활성 상태와 자격 증명 버전은 유지한다. 인증 완료 자체로 로그인시키지 않는다. */
    @Test
    void confirmsBothEmailsOnceWithoutLogin(CapturedOutput output) throws Exception {
        EmailVerificationMail mail = signUp();
        Instant verified = NOW.plusSeconds(2);
        when(clock.instant()).thenReturn(verified);
        confirm(mail).andExpect(status().isNoContent()).andExpect(content().string(""))
                .andExpect(header().doesNotExist("Set-Cookie"));
        assertThat(time("select verified_at from auth_identity where provider_subject = ?", email)).isEqualTo(verified);
        assertThat(time("select email_verified_at from account where email = ?", email)).isEqualTo(verified);
        assertThat(time("select consumed_at from auth_challenge where id = ?", mail.challengeId())).isEqualTo(verified);
        assertThat(jdbc.queryForObject("""
                select count(*) from account a join auth_identity i on a.id = i.account_id
                where i.provider_subject = ? and i.credential_version = 1 and a.status = 'ACTIVE'
                and a.info_version = 1 and a.row_version = 1
                """, Integer.class, email)).isOne();

        when(clock.instant()).thenReturn(verified.plusSeconds(1));
        expectInvalid(confirm(mail));
        assertThat(time("select verified_at from auth_identity where provider_subject = ?", email)).isEqualTo(verified);
        assertThat(output.getAll()).doesNotContain(email, mail.secret().value());
    }

    /** 인증에 성공한 링크 이외의 이메일 링크만 닫고, 비밀번호 재설정 요청은 살려 둔다. */
    @Test
    void originalLinkRemainsUsableAndClosesOnlySiblingEmailLinks() throws Exception {
        EmailVerificationMail original = signUp();
        UUID resetId = UUID.randomUUID();
        jdbc.update("""
                insert into auth_challenge (id, account_id, identity_id, purpose, target, secret_digest,
                    failed_attempts, created_at, expires_at)
                select ?, account_id, identity_id, 'PASSWORD_RESET', target, secret_digest,
                    0, created_at, expires_at from auth_challenge where id = ?
                """, resetId, original.challengeId());
        expectInvalid(confirm(resetId, original.secret().value()));

        resend(email);
        EmailVerificationMail second = outbox.remove();
        assertThat(second.challengeId()).isNotEqualTo(original.challengeId());
        assertThat(second.secret().value()).isNotEqualTo(original.secret().value());
        assertThat(activeLinks()).isEqualTo(2);
        confirm(original).andExpect(status().isNoContent());
        expectInvalid(confirm(second));
        assertThat(time("select invalidated_at from auth_challenge where id = ?", second.challengeId())).isEqualTo(NOW);
        assertThat(time("select invalidated_at from auth_challenge where id = ?", resetId)).isNull();
        assertThat(time("select consumed_at from auth_challenge where id = ?", resetId)).isNull();
    }

    /** 다른 알림 주소는 인증하지 않는다. 재발송도 알림 주소가 아니라 로그인 이메일로 간다. */
    @Test
    void differentContactEmailDoesNotBecomeVerified() throws Exception {
        signUp();
        String contact = UUID.randomUUID() + "@example.com";
        jdbc.update("update account set email = ?, notify_email = false where email = ?", contact, email);
        resend(email);
        EmailVerificationMail mail = outbox.remove();
        assertThat(mail.recipient().value()).isEqualTo(email);
        confirm(mail).andExpect(status().isNoContent());
        assertThat(time("select verified_at from auth_identity where provider_subject = ?", email)).isEqualTo(NOW);
        assertThat(time("select email_verified_at from account where email = ?", contact)).isNull();
        assertThat(jdbc.queryForObject("select notify_email from account where email = ?", Boolean.class, contact))
                .isFalse();
    }

    /** 요청이 없거나 토큰이 틀렸을 때, 만료 시각에 도달했을 때 모두 인증을 거절한다. */
    @Test
    void invalidAndExpiredLinksNeverVerifyTheAccount() throws Exception {
        EmailVerificationMail mail = signUp();
        expectInvalid(confirm(UUID.randomUUID(), mail.secret().value()));
        expectInvalid(confirm(mail.challengeId(), OneTimeSecret.generate().value()));
        when(clock.instant()).thenReturn(mail.expiresAt());
        expectInvalid(confirm(mail));
        assertThat(time("select verified_at from auth_identity where provider_subject = ?", email)).isNull();
        assertThat(time("select consumed_at from auth_challenge where id = ?", mail.challengeId())).isNull();
        resend(email);
        EmailVerificationMail replacement = outbox.remove();
        assertThat(replacement.expiresAt()).isEqualTo(mail.expiresAt().plusSeconds(86_400));
        confirm(replacement).andExpect(status().isNoContent());
    }

    /** 미가입·인증 완료 상태에는 같은 빈 성공 응답을 주고 새 링크를 만들지 않는다. */
    @Test
    void resendHidesRegistrationAndVerificationStatus() throws Exception {
        resend(UUID.randomUUID() + "@example.com");
        assertThat(outbox).isEmpty();
        EmailVerificationMail mail = signUp();
        confirm(mail).andExpect(status().isNoContent());
        resend(email);
        assertThat(outbox).isEmpty();
        assertThat(activeLinks()).isZero();
    }

    /** 가입 전에 다른 사람이 요청한 재발송 때문에 가입 직후의 정상 재발송이 막히지 않는다. */
    @Test
    void unknownAddressDoesNotUseUpResendQuota() throws Exception {
        resend(email);
        signUp();
        resend(email);
        assertThat(outbox).hasSize(1);
        assertThat(activeLinks()).isEqualTo(2);
    }

    /** 탈퇴한 회원의 남은 링크를 사용할 수 없으며 재발송을 요청해도 발급하지 않는다. */
    @Test
    void withdrawnAccountCannotConfirmOrResend() throws Exception {
        EmailVerificationMail mail = signUp();
        jdbc.update("update account set status = 'WITHDRAWN' where email = ?", email);
        expectInvalid(confirm(mail));
        resend(email);
        assertThat(outbox).isEmpty();
        assertThat(time("select verified_at from auth_identity where provider_subject = ?", email)).isNull();
    }

    /** 가입 발송을 빼고 동일 주소의 앞뒤 공백과 대소문자를 통일해 1분 및 이동 24시간 한도를 지킨다. */
    @Test
    void enforcesBothResendWindowsForTheNormalizedEmail() throws Exception {
        signUp();
        resend("  " + email.toUpperCase(Locale.ROOT) + "  ");
        when(clock.instant()).thenReturn(NOW.plusMillis(59_999));
        resend(email);
        assertThat(outbox).hasSize(1);
        for (int i = 1; i <= 4; i++) {
            when(clock.instant()).thenReturn(NOW.plusSeconds(i * 60L));
            resend(email);
        }
        when(clock.instant()).thenReturn(NOW.plusSeconds(86_400).minusMillis(1));
        resend(email);
        assertThat(outbox).hasSize(5);
        when(clock.instant()).thenReturn(NOW.plusSeconds(86_400));
        resend(email);
        assertThat(outbox).hasSize(6);
    }

    /** Redis 장애가 나면 우회 발송하지 않고 503으로 재시도를 안내한다. */
    @Test
    void failsClosedWhenRedisIsUnavailable() throws Exception {
        signUp();
        doThrow(new RedisConnectionFailureException("연결 실패")).when(redis)
                .execute(ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any(Object[].class));
        postJson(RESEND, emailBody(email)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        postJson(RESEND, emailBody(UUID.randomUUID() + "@example.com")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        assertThat(outbox).isEmpty();
        assertThat(activeLinks()).isOne();
    }

    /** 로그인 수단 저장이 실패하면 사용·무효화한 링크도 원래 상태로 돌아간다. */
    @Test
    void rollsBackConsumptionAndInvalidationTogether() throws Exception {
        EmailVerificationMail mail = signUp();
        resend(email);
        doThrow(new IllegalStateException("저장 실패")).when(accounts).saveEmailVerification(any());
        confirm(mail).andExpect(status().isInternalServerError());
        assertThat(activeLinks()).isEqualTo(2);
        assertThat(time("select verified_at from auth_identity where provider_subject = ?", email)).isNull();
    }

    /** 메일 요청 실패는 이미 커밋한 링크를 취소하지 않는다. 실패 로그에도 주소와 토큰을 남기지 않는다. */
    @Test
    void mailFailureDoesNotInvalidateExistingLink(CapturedOutput output) throws Exception {
        EmailVerificationMail mail = signUp();
        doThrow(new IllegalStateException(email)).when(mailPort).sendEmailVerification(any());
        resend(email);
        assertThat(activeLinks()).isEqualTo(2);
        assertThat(output.getAll()).contains("인증 메일 발송 요청에 실패했다")
                .doesNotContain(email, mail.secret().value());
        confirm(mail).andExpect(status().isNoContent());
    }

    /** 같은 링크의 두 번 제출은 한 번만 처리한다. */
    @Test
    void onlyOneSubmissionOfTheSameLinkSucceeds() throws Exception {
        EmailVerificationMail mail = signUp();
        Callable<Integer> submit = () -> confirm(mail).andReturn().getResponse().getStatus();
        assertThat(race(submit, submit)).containsExactlyInAnyOrder(204, 400);
        assertThat(activeLinks()).isZero();
    }

    /** 다른 두 링크도 같은 로그인 수단을 잠그므로 한 번만 성공한다. */
    @Test
    void twoDifferentValidLinksCannotBothSucceed() throws Exception {
        EmailVerificationMail first = signUp();
        resend(email);
        EmailVerificationMail second = outbox.remove();
        List<Integer> statuses = race(() -> confirm(first).andReturn().getResponse().getStatus(),
                () -> confirm(second).andReturn().getResponse().getStatus());
        assertThat(statuses).containsExactlyInAnyOrder(204, 400);
        assertThat(activeLinks()).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from auth_challenge where target = ? and consumed_at is not null
                """, Integer.class, email)).isOne();
    }

    /** 재발송이 인증과 겹치면 어느 요청이 먼저 끝나도 사용할 수 있는 링크가 남지 않는다. */
    @Test
    void resendCannotLeaveAnOpenLinkAfterConfirmation() throws Exception {
        EmailVerificationMail mail = signUp();
        assertThat(race(() -> confirm(mail).andReturn().getResponse().getStatus(),
                () -> postJson(RESEND, emailBody(email)).andReturn().getResponse().getStatus()))
                .containsExactly(204, 204);
        assertThat(activeLinks()).isZero();
        assertThat(time("select verified_at from auth_identity where provider_subject = ?", email)).isEqualTo(NOW);
    }

    /** 한꺼번에 재발송을 요청해도 Redis에서 한 건만 허용한다. */
    @Test
    void parallelResendsIssueOnlyOneLink() throws Exception {
        signUp();
        Callable<Integer> send = () -> postJson(RESEND, emailBody(email)).andReturn().getResponse().getStatus();
        assertThat(race(send, send)).containsExactly(204, 204);
        assertThat(outbox).hasSize(1);
        assertThat(activeLinks()).isEqualTo(2);
    }

    /** POST 두 경로 외에는 인증이 필요하다. 값이 빠지거나 형식이 잘못된 경우에는 공통 오류로 답한다. */
    @Test
    void opensOnlyExactPostPathsAndValidatesInput() throws Exception {
        for (String path : List.of(CONFIRM, RESEND)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            postJson(path + "/other", "{}").andExpect(status().isUnauthorized());
            postJson(path, "{}").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("REQUEST_INVALID"));
        }
        postJson(RESEND, emailBody("invalid")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("email"));
        postJson(CONFIRM, """
                {"challengeId":"invalid","token":"value"}""").andExpect(status().isBadRequest());
    }

    /** 가입 API로 발급된 실제 링크를 테스트용 발송 창구에서 꺼낸다. */
    private EmailVerificationMail signUp() throws Exception {
        postJson("/api/v1/accounts", """
                {"email":"%s","password":"correct-horse-battery","role":"OWNER","agreedTerms":[
                    {"type":"SERVICE_TERMS","version":"0.1"},{"type":"PRIVACY_POLICY","version":"0.1"}]}
                """.formatted(email)).andExpect(status().isCreated());
        return outbox.remove();
    }

    /** 메일에 들어 있던 요청 ID와 토큰을 보낸다. */
    private ResultActions confirm(EmailVerificationMail mail) throws Exception {
        return confirm(mail.challengeId(), mail.secret().value());
    }

    /** 직접 지정한 ID와 원문 조합을 인증 API로 보낸다. */
    private ResultActions confirm(UUID challengeId, String token) throws Exception {
        return postJson(CONFIRM, """
                {"challengeId":"%s","token":"%s"}""".formatted(challengeId, token));
    }

    /** 사용할 수 없는 모든 링크에 같은 업무 오류가 반환되는지 확인한다. */
    private void expectInvalid(ResultActions response) throws Exception {
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACCOUNT_EMAIL_VERIFICATION_INVALID"));
    }

    /** 사용자 상태나 한도와 관계없이 유효한 형식에 같은 응답이 오는지 확인한다. */
    private void resend(String address) throws Exception {
        postJson(RESEND, emailBody(address)).andExpect(status().isNoContent()).andExpect(content().string(""));
    }

    /** 재발송 본문을 만든다. */
    private String emailBody(String address) {
        return """
                {"email":"%s"}""".formatted(address);
    }

    /** 보안 필터와 실제 컨트롤러를 거쳐 JSON 요청을 실행한다. */
    private ResultActions postJson(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** DB에 저장된 인증 시각을 UTC 기준으로 확인한다. */
    private Instant time(String sql, Object parameter) {
        Timestamp value = jdbc.queryForObject(sql, Timestamp.class, parameter);
        return value == null ? null : value.toInstant();
    }

    /** 해당 로그인 주소에서 사용·무효화 처리가 남은 이메일 인증 링크를 센다. */
    private int activeLinks() {
        return jdbc.queryForObject("""
                select count(*) from auth_challenge where target = ? and purpose = 'EMAIL_VERIFY'
                    and consumed_at is null and invalidated_at is null
                """, Integer.class, email);
    }

    /** 독립된 두 요청을 같은 출발선에서 시작시킨다. 교착 상태로 기다리면 테스트가 실패한다. */
    private List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return first.call();
            });
            var right = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS));
        }
    }
}
