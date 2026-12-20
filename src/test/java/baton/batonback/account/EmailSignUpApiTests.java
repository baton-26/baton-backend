package baton.batonback.account;

import baton.batonback.DataStoreTestConfiguration;
import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.VerificationMailPort;
import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 이메일 가입 API를 실제 PostgreSQL로 검사한다.
 *
 * <p>보안 필터, 공통 오류 처리, 트랜잭션, 커밋 뒤 이벤트를 실제 구성 그대로 거친다. 메일을 보내는 창구만
 * 가짜로 바꿔, 언제 어떤 값으로 불렸는지 확인한다. 테스트들이 같은 DB를 함께 쓰므로 이메일은 매번 새로 만든다.
 */
@SpringBootTest(properties = "baton.signup.enabled=true")
@AutoConfigureMockMvc
@Import(DataStoreTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class EmailSignUpApiTests {

    private static final String ACCOUNTS = "/api/v1/accounts";
    private static final String PASSWORD = "correct-horse-battery";
    private static final String REQUIRED_TERMS = """
            {"type": "SERVICE_TERMS", "version": "0.1"}, {"type": "PRIVACY_POLICY", "version": "0.1"}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private VerificationMailPort mailPort;

    @MockitoSpyBean
    private AuthChallengeRepository challenges;

    /** 로그인하지 않고도 가입할 수 있다. 201과 새 회원 ID를 준다. */
    @Test
    void signsUpWithoutLogin() throws Exception {
        signUp(newEmail(), PASSWORD, "OWNER", REQUIRED_TERMS)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.*", hasSize(1)));
    }

    /** 새 회원은 이용 상태가 정상이고 이메일은 확인 전이다. 이메일은 공백을 지우고 소문자로 저장한다. */
    @Test
    void storesActiveAccountWithNormalizedEmail() throws Exception {
        String suffix = UUID.randomUUID().toString();

        UUID accountId = signUpAndGetId("  Owner." + suffix.toUpperCase() + "@Example.COM ", "INSTRUCTOR",
                REQUIRED_TERMS);

        Map<String, Object> account = jdbc.queryForMap("SELECT * FROM account WHERE id = ?", accountId);
        assertThat(account)
                .containsEntry("role", "INSTRUCTOR")
                .containsEntry("status", "ACTIVE")
                .containsEntry("email", "owner." + suffix + "@example.com")
                .containsEntry("email_verified_at", null)
                .containsEntry("name", null)
                .containsEntry("phone", null)
                .containsEntry("notify_new_match", true)
                .containsEntry("notify_interview_change", true)
                .containsEntry("notify_email", true)
                .containsEntry("info_version", 1)
                .containsEntry("row_version", 0L)
                .containsEntry("withdrawn_at", null)
                .containsEntry("erased_at", null);
        assertThat(account.get("created_at")).isNotNull().isEqualTo(account.get("updated_at"));
    }

    /** 비밀번호는 원문이 아니라 bcrypt 해시로 저장한다. 로그인 수단은 이메일 방식이고 아직 인증 전이다. */
    @Test
    void storesPasswordAsHash() throws Exception {
        String email = newEmail();

        UUID accountId = signUpAndGetId(email, "OWNER", REQUIRED_TERMS);

        Map<String, Object> identity = jdbc.queryForMap("SELECT * FROM auth_identity WHERE account_id = ?",
                accountId);
        String passwordHash = (String) identity.get("password_hash");
        assertThat(identity)
                .containsEntry("provider", "EMAIL")
                .containsEntry("provider_subject", email)
                .containsEntry("credential_version", 1)
                .containsEntry("verified_at", null);
        assertThat(passwordHash).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, passwordHash)).isTrue();
        assertThat(passwordEncoder.matches(PASSWORD + "x", passwordHash)).isFalse();
    }

    /** 동의한 약관을 종류마다 한 줄씩, 현재 버전으로 남긴다. 선택 약관은 동의했을 때만 남긴다. */
    @Test
    void storesTermsAcceptances() throws Exception {
        UUID requiredOnly = signUpAndGetId(newEmail(), "OWNER", REQUIRED_TERMS);
        UUID withOptional = signUpAndGetId(newEmail(), "OWNER",
                REQUIRED_TERMS + ", {\"type\": \"MARKETING_EMAIL\", \"version\": \"0.1\"}");

        assertThat(termsOf(requiredOnly)).containsExactlyInAnyOrder("SERVICE_TERMS 0.1", "PRIVACY_POLICY 0.1");
        assertThat(termsOf(withOptional)).containsExactlyInAnyOrder("SERVICE_TERMS 0.1", "PRIVACY_POLICY 0.1",
                "MARKETING_EMAIL 0.1");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM terms_acceptance t JOIN account a ON a.id = t.account_id"
                + " WHERE t.account_id = ? AND t.withdrawn_at IS NULL AND t.agreed_at = a.created_at", Integer.class,
                withOptional)).isEqualTo(3);
    }

    /** 이메일 인증 요청은 토큰의 해시만 저장하고 24시간 뒤에 만료된다. 메일 창구에는 토큰 원문이 간다. */
    @Test
    void storesChallengeDigestAndSendsRawTokenToMail() throws Exception {
        String email = newEmail();

        UUID accountId = signUpAndGetId(email, "OWNER", REQUIRED_TERMS);

        EmailVerificationMail mail = sentMail();
        Map<String, Object> challenge = jdbc.queryForMap(
                "SELECT c.*, c.expires_at - c.created_at = interval '24 hours' AS expires_in_24_hours,"
                        + " c.created_at = a.created_at AS issued_at_sign_up, i.id AS identity"
                        + " FROM auth_challenge c JOIN account a ON a.id = c.account_id"
                        + " JOIN auth_identity i ON i.account_id = a.id WHERE c.account_id = ?", accountId);
        String token = mail.secret().value();
        assertThat(challenge)
                .containsEntry("id", mail.challengeId())
                .containsEntry("identity_id", challenge.get("identity"))
                .containsEntry("purpose", "EMAIL_VERIFY")
                .containsEntry("target", email)
                .containsEntry("failed_attempts", 0)
                .containsEntry("consumed_at", null)
                .containsEntry("invalidated_at", null)
                .containsEntry("expires_in_24_hours", true)
                .containsEntry("issued_at_sign_up", true);
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        assertThat((byte[]) challenge.get("secret_digest"))
                .isEqualTo(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)))
                .isNotEqualTo(token.getBytes(StandardCharsets.UTF_8));
        assertThat(mail.recipient().value()).isEqualTo(email);
        assertThat(mail.expiresAt()).isEqualTo(
                ((java.sql.Timestamp) challenge.get("expires_at")).toInstant());
    }

    /**
     * 인증 메일은 커밋이 끝난 뒤에 요청한다. 메일 창구가 불린 순간, 다른 DB 연결에서도 새 회원이 보여야 한다.
     * 커밋 전에 불렸다면 다른 연결에서는 아직 보이지 않는다.
     */
    @Test
    void requestsMailOnlyAfterCommit() throws Exception {
        String email = newEmail();
        AtomicInteger rowsSeenFromOtherConnection = new AtomicInteger(-1);
        doAnswer(invocation -> {
            rowsSeenFromOtherConnection.set(countIdentitiesOnNewConnection(email));
            return null;
        }).when(mailPort).sendEmailVerification(any());

        signUp(email, PASSWORD, "OWNER", REQUIRED_TERMS).andExpect(status().isCreated());

        assertThat(rowsSeenFromOtherConnection).hasValue(1);
    }

    /** 이미 가입된 이메일은 409로 거절한다. 대소문자나 앞뒤 공백만 다른 주소도 같은 이메일로 본다. */
    @Test
    void rejectsAlreadyRegisteredEmail() throws Exception {
        String email = newEmail();
        signUp(email, PASSWORD, "OWNER", REQUIRED_TERMS).andExpect(status().isCreated());

        for (String sameEmail : List.of(email, " " + email.toUpperCase() + " ")) {
            signUp(sameEmail, "another-password", "INSTRUCTOR", REQUIRED_TERMS)
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("ACCOUNT_EMAIL_ALREADY_REGISTERED"))
                    .andExpect(jsonPath("$.detail").value("이미 가입된 이메일입니다."))
                    .andExpect(jsonPath("$.errors").doesNotExist())
                    .andExpect(content().string(not(containsString(email))));
        }

        assertThat(countIdentitiesOnNewConnection(email)).isEqualTo(1);
        verify(mailPort, times(1)).sendEmailVerification(any());
    }

    /** 값이 빠진 요청은 400과 입력란별 오류로 답한다. */
    @Test
    void rejectsMissingValues() throws Exception {
        mockMvc.perform(post(ACCOUNTS).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(jsonPath("$.errors[*].field",
                        containsInAnyOrder("email", "password", "role", "agreedTerms")))
                .andExpect(jsonPath("$.errors[?(@.field == 'email')].code").value("NOT_BLANK"))
                .andExpect(jsonPath("$.errors[?(@.field == 'password')].code").value("NOT_NULL"));

        verify(mailPort, never()).sendEmailVerification(any());
    }

    /**
     * 규칙에 맞지 않는 값은 400으로 거절하고, 고칠 입력란을 한 번에 모두 알려 준다.
     * 아무것도 저장하지 않고 메일도 요청하지 않는다. 응답에 입력한 비밀번호를 되돌려 주지 않는다.
     */
    @Test
    void rejectsInvalidValuesAllAtOnce() throws Exception {
        String badEmail = "not-an-email-" + UUID.randomUUID();
        int accountsBefore = countAccounts();

        signUp(badEmail, "short7!", "OPERATOR", "{\"type\": \"SERVICE_TERMS\", \"version\": \"0.1\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(jsonPath("$.errors", hasSize(4)))
                .andExpect(jsonPath("$.errors[?(@.field == 'email')].code").value("EMAIL"))
                .andExpect(jsonPath("$.errors[?(@.field == 'password')].code").value("SIZE"))
                .andExpect(jsonPath("$.errors[?(@.field == 'role')].code").value("UNSUPPORTED_ROLE"))
                .andExpect(jsonPath("$.errors[?(@.field == 'agreedTerms')].code").value("REQUIRED"))
                .andExpect(content().string(not(containsString("short7!"))))
                .andExpect(content().string(not(containsString(badEmail))));

        assertThat(countAccounts()).isEqualTo(accountsBefore);
        verify(mailPort, never()).sendEmailVerification(any());
    }

    /** 운영자 역할로는 가입할 수 없다. */
    @Test
    void rejectsOperatorRole() throws Exception {
        signUp(newEmail(), PASSWORD, "OPERATOR", REQUIRED_TERMS)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value("role"))
                .andExpect(jsonPath("$.errors[0].code").value("UNSUPPORTED_ROLE"));
    }

    /** 72바이트보다 긴 비밀번호는 잘라서 받지 않고 거절한다. */
    @Test
    void rejectsPasswordLongerThan72Bytes() throws Exception {
        signUp(newEmail(), "a".repeat(73), "OWNER", REQUIRED_TERMS)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("password"))
                .andExpect(jsonPath("$.errors[0].code").value("SIZE"));

        signUp(newEmail(), "a".repeat(72), "OWNER", REQUIRED_TERMS).andExpect(status().isCreated());
    }

    /** 지금과 다른 버전의 약관, 모르는 약관, 값이 빠진 약관 항목은 받지 않는다. */
    @Test
    void rejectsInvalidTerms() throws Exception {
        signUp(newEmail(), PASSWORD, "OWNER", """
                {"type": "SERVICE_TERMS", "version": "0.1"}, {"type": "PRIVACY_POLICY", "version": "0.0"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("agreedTerms"))
                .andExpect(jsonPath("$.errors[0].code").value("OUTDATED_VERSION"));

        signUp(newEmail(), PASSWORD, "OWNER", REQUIRED_TERMS + ", {\"type\": \"UNKNOWN\", \"version\": \"0.1\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_TYPE"));

        signUp(newEmail(), PASSWORD, "OWNER", REQUIRED_TERMS + ", {\"type\": \"MARKETING_EMAIL\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("agreedTerms[2].version"))
                .andExpect(jsonPath("$.errors[0].code").value("NOT_BLANK"));
    }

    /** 형식이 깨진 본문은 400으로 답한다. */
    @Test
    void rejectsMalformedBody() throws Exception {
        mockMvc.perform(post(ACCOUNTS).contentType(MediaType.APPLICATION_JSON).content("{\"email\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"));
    }

    /**
     * 가입 처리 도중 저장 하나가 실패하면 앞서 저장한 회원, 로그인 수단, 약관 동의도 모두 취소된다.
     * 저장되지 않은 회원에게는 메일도 요청하지 않는다.
     */
    @Test
    void rollsBackEverythingWhenAnyStepFails() throws Exception {
        String email = newEmail();
        int accountsBefore = countAccounts();
        int termsBefore = jdbc.queryForObject("SELECT count(*) FROM terms_acceptance", Integer.class);
        doThrow(new IllegalStateException("저장 실패를 흉내 낸다")).when(challenges).add(any(AuthChallenge.class));

        signUp(email, PASSWORD, "OWNER", REQUIRED_TERMS)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("SERVER_ERROR"));

        assertThat(countAccounts()).isEqualTo(accountsBefore);
        assertThat(countIdentitiesOnNewConnection(email)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM terms_acceptance", Integer.class)).isEqualTo(termsBefore);
        verify(mailPort, never()).sendEmailVerification(any());
    }

    /**
     * 메일 발송 요청이 실패해도 가입은 그대로 성공이다. 실패는 로그로만 남기고,
     * 그 로그에 받는 주소나 토큰이 섞일 수 있는 예외 메시지는 남기지 않는다.
     */
    @Test
    void keepsSignUpWhenMailRequestFails(CapturedOutput output) throws Exception {
        String email = newEmail();
        doThrow(new IllegalStateException("메일 서버 오류: " + email)).when(mailPort).sendEmailVerification(any());

        UUID accountId = signUpAndGetId(email, "OWNER", REQUIRED_TERMS);

        UUID challengeId = jdbc.queryForObject("SELECT id FROM auth_challenge WHERE account_id = ?", UUID.class,
                accountId);
        assertThat(countIdentitiesOnNewConnection(email)).isEqualTo(1);
        assertThat(output.getAll())
                .contains("인증 메일 발송 요청에 실패했다")
                .contains(challengeId.toString())
                .contains("IllegalStateException")
                .doesNotContain(email);
    }

    /** 가입과 거절을 처리하는 동안 로그에 이메일, 비밀번호, 토큰이 남지 않는다. */
    @Test
    void leavesNoSecretsInLogs(CapturedOutput output) throws Exception {
        String email = newEmail();
        String password = "log-check-" + UUID.randomUUID();

        signUp(email, password, "OWNER", REQUIRED_TERMS).andExpect(status().isCreated());
        String token = sentMail().secret().value();
        signUp(email, password, "OWNER", REQUIRED_TERMS).andExpect(status().isConflict());
        signUp(email, password, "OPERATOR", REQUIRED_TERMS).andExpect(status().isBadRequest());

        assertThat(output.getAll())
                .doesNotContain(email)
                .doesNotContain(password)
                .doesNotContain(token);
    }

    /** 회원 경로에서는 가입(POST)만 열고 같은 주소의 다른 요청과 하위 주소는 막는다. */
    @Test
    void opensOnlySignUpWithoutLogin() throws Exception {
        mockMvc.perform(get(ACCOUNTS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_LOGIN_REQUIRED"));
        mockMvc.perform(post(ACCOUNTS + "/anything").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(ACCOUNTS + "/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    /**
     * 가입을 요청한다.
     *
     * @param email 이메일
     * @param password 비밀번호
     * @param role 역할 코드
     * @param terms 동의한 약관 항목들을 JSON으로 쓴 글. 배열의 대괄호는 빼고 쓴다
     * @return 응답을 검사할 수 있는 결과
     * @throws Exception 요청을 보내지 못한 경우
     */
    private ResultActions signUp(String email, String password, String role, String terms) throws Exception {
        String body = """
                {"email": "%s", "password": "%s", "role": "%s", "agreedTerms": [%s]}"""
                .formatted(email, password, role, terms);
        return mockMvc.perform(post(ACCOUNTS).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /**
     * 기본 비밀번호로 가입하고 새 회원 ID를 꺼낸다. 가입이 성공하지 않으면 실패한다.
     *
     * @param email 이메일
     * @param role 역할 코드
     * @param terms 동의한 약관 항목들
     * @return 새 회원 ID
     * @throws Exception 요청을 보내지 못한 경우
     */
    private UUID signUpAndGetId(String email, String role, String terms) throws Exception {
        String response = signUp(email, PASSWORD, role, terms)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(response.replaceAll(".*\"id\"\\s*:\\s*\"([^\"]+)\".*", "$1"));
    }

    /**
     * 메일 창구가 한 번 불렸는지 확인하고 그때 받은 값을 꺼낸다.
     *
     * @return 메일 창구에 넘어온 인증 메일 정보
     */
    private EmailVerificationMail sentMail() {
        ArgumentCaptor<EmailVerificationMail> captor = ArgumentCaptor.forClass(EmailVerificationMail.class);
        verify(mailPort, times(1)).sendEmailVerification(captor.capture());
        return captor.getValue();
    }

    /**
     * 회원이 동의한 약관을 "종류 버전" 모양으로 읽는다.
     *
     * @param accountId 회원 ID
     * @return 동의 기록 목록
     */
    private List<String> termsOf(UUID accountId) {
        return jdbc.queryForList("SELECT terms_type || ' ' || terms_version FROM terms_acceptance"
                + " WHERE account_id = ?", String.class, accountId);
    }

    /**
     * 저장된 회원 수를 센다.
     *
     * @return 회원 수
     */
    private int countAccounts() {
        return jdbc.queryForObject("SELECT count(*) FROM account", Integer.class);
    }

    /**
     * 새로 연 DB 연결에서 이 이메일의 로그인 수단 수를 센다. 커밋된 데이터만 보인다.
     *
     * @param email 로그인 이메일
     * @return 커밋된 로그인 수단 수
     * @throws Exception 조회하지 못한 경우
     */
    private int countIdentitiesOnNewConnection(String email) throws Exception {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT count(*) FROM auth_identity WHERE provider = 'EMAIL' AND provider_subject = ?")) {
            statement.setString(1, email);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    /**
     * 다른 테스트와 겹치지 않는 이메일을 만든다.
     *
     * @return 소문자로 된 새 이메일
     */
    private static String newEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }
}
