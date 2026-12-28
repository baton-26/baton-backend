package baton.batonback.account;

import baton.batonback.DataStoreTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Flyway가 실제 PostgreSQL에 만든 회원 테이블 4개의 칸과 제약을 검사한다.
 *
 * <p>칸은 ERD 설명({@code docs/erd.md} 4장)과, 제약은 5장과 대조한다. 제약은 이름까지 확인해
 * 다른 제약에 걸려 우연히 통과하는 일을 막는다. 컨텍스트를 한 번만 띄우도록 지역 테스트와 같은 구성을 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(DataStoreTestConfiguration.class)
class AccountSchemaTests {

    @Autowired
    private JdbcTemplate jdbc;

    /** account의 칸 이름, 타입, 필수 여부가 ERD와 같다. */
    @Test
    void accountColumnsMatchErd() {
        assertThat(columnsOf("account")).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("role", "text NOT NULL"),
                Map.entry("status", "text NOT NULL"),
                Map.entry("name", "text"),
                Map.entry("phone", "text"),
                Map.entry("phone_verified_at", "timestamp with time zone"),
                Map.entry("email", "text"),
                Map.entry("email_verified_at", "timestamp with time zone"),
                Map.entry("notify_new_match", "boolean NOT NULL"),
                Map.entry("notify_interview_change", "boolean NOT NULL"),
                Map.entry("notify_email", "boolean NOT NULL"),
                Map.entry("info_version", "integer NOT NULL"),
                Map.entry("row_version", "bigint NOT NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"),
                Map.entry("withdrawn_at", "timestamp with time zone"),
                Map.entry("erased_at", "timestamp with time zone")));
    }

    /** auth_identity의 칸 이름, 타입, 필수 여부가 ERD와 같다. */
    @Test
    void authIdentityColumnsMatchErd() {
        assertThat(columnsOf("auth_identity")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "id", "uuid NOT NULL",
                "account_id", "uuid NOT NULL",
                "provider", "text NOT NULL",
                "provider_subject", "text NOT NULL",
                "password_hash", "text",
                "credential_version", "integer NOT NULL",
                "verified_at", "timestamp with time zone",
                "created_at", "timestamp with time zone NOT NULL"));
    }

    /** auth_challenge의 칸 이름, 타입, 필수 여부가 ERD와 같다. */
    @Test
    void authChallengeColumnsMatchErd() {
        assertThat(columnsOf("auth_challenge")).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("account_id", "uuid"),
                Map.entry("identity_id", "uuid"),
                Map.entry("purpose", "text NOT NULL"),
                Map.entry("target", "text NOT NULL"),
                Map.entry("secret_digest", "bytea NOT NULL"),
                Map.entry("failed_attempts", "integer NOT NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("expires_at", "timestamp with time zone NOT NULL"),
                Map.entry("consumed_at", "timestamp with time zone"),
                Map.entry("invalidated_at", "timestamp with time zone")));
    }

    /** terms_acceptance의 칸 이름, 타입, 필수 여부가 ERD와 같다. */
    @Test
    void termsAcceptanceColumnsMatchErd() {
        assertThat(columnsOf("terms_acceptance")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "id", "uuid NOT NULL",
                "account_id", "uuid NOT NULL",
                "terms_type", "text NOT NULL",
                "terms_version", "text NOT NULL",
                "agreed_at", "timestamp with time zone NOT NULL",
                "withdrawn_at", "timestamp with time zone"));
    }

    /** 값을 주지 않으면 알림 수신은 모두 true, 잠금 버전은 0, 자격 증명 버전은 1로 시작한다. */
    @Test
    void defaultsFollowErd() {
        UUID accountId = insertAccount("OWNER", "ACTIVE");
        UUID identityId = insertEmailIdentity(accountId);

        assertThat(jdbc.queryForMap(
                "SELECT notify_new_match, notify_interview_change, notify_email, row_version FROM account"
                        + " WHERE id = ?", accountId))
                .containsEntry("notify_new_match", true)
                .containsEntry("notify_interview_change", true)
                .containsEntry("notify_email", true)
                .containsEntry("row_version", 0L);
        assertThat(jdbc.queryForObject("SELECT credential_version FROM auth_identity WHERE id = ?", Integer.class,
                identityId)).isEqualTo(1);
    }

    /** 역할과 이용 상태는 ERD에 정한 코드만 들어간다. */
    @Test
    void accountAcceptsOnlyKnownRoleAndStatus() {
        for (String role : new String[] {"OWNER", "INSTRUCTOR", "OPERATOR"}) {
            assertThatCode(() -> insertAccount(role, "ACTIVE")).doesNotThrowAnyException();
        }
        for (String status : new String[] {"ACTIVE", "SUSPENDED", "WITHDRAWN"}) {
            assertThatCode(() -> insertAccount("OWNER", status)).doesNotThrowAnyException();
        }
        assertViolates("account_role_check", () -> insertAccount("ADMIN", "ACTIVE"));
        assertViolates("account_status_check", () -> insertAccount("OWNER", "PENDING"));
    }

    /** 로그인 공급자는 ERD에 정한 코드만 들어간다. */
    @Test
    void identityAcceptsOnlyKnownProvider() {
        for (String provider : new String[] {"GOOGLE", "KAKAO", "NAVER"}) {
            assertThatCode(() -> insertIdentity(insertAccount("OWNER", "ACTIVE"), provider, unique("subject"), null, 1))
                    .doesNotThrowAnyException();
        }
        assertViolates("auth_identity_provider_check",
                () -> insertIdentity(insertAccount("OWNER", "ACTIVE"), "APPLE", unique("subject"), null, 1));
    }

    /** 이메일 로그인은 비밀번호 해시가 반드시 있어야 하고, 소셜 로그인은 해시를 가질 수 없다. */
    @Test
    void passwordHashIsRequiredOnlyForEmailIdentity() {
        assertViolates("auth_identity_password_hash_check",
                () -> insertIdentity(insertAccount("OWNER", "ACTIVE"), "EMAIL", unique("email"), null, 1));
        assertViolates("auth_identity_password_hash_check",
                () -> insertIdentity(insertAccount("OWNER", "ACTIVE"), "KAKAO", unique("subject"), "{bcrypt}x", 1));
    }

    /** 회원 한 명은 로그인 수단을 하나만 가진다. */
    @Test
    void accountHasAtMostOneIdentity() {
        UUID accountId = insertAccount("OWNER", "ACTIVE");
        insertEmailIdentity(accountId);

        assertViolates("auth_identity_account_id_key", () -> insertEmailIdentity(accountId));
    }

    /** 같은 공급자의 같은 식별자로 두 번 가입하지 못한다. 공급자가 다르면 같은 식별자를 쓸 수 있다. */
    @Test
    void providerSubjectIsUniquePerProvider() {
        String subject = unique("same");
        insertIdentity(insertAccount("OWNER", "ACTIVE"), "EMAIL", subject, "{bcrypt}x", 1);

        assertViolates("auth_identity_provider_provider_subject_key",
                () -> insertIdentity(insertAccount("INSTRUCTOR", "ACTIVE"), "EMAIL", subject, "{bcrypt}x", 1));
        assertThatCode(() -> insertIdentity(insertAccount("INSTRUCTOR", "ACTIVE"), "GOOGLE", subject, null, 1))
                .doesNotThrowAnyException();
    }

    /** 자격 증명 버전은 1 이상이다. */
    @Test
    void credentialVersionStartsAtOne() {
        assertViolates("auth_identity_credential_version_check",
                () -> insertIdentity(insertAccount("OWNER", "ACTIVE"), "EMAIL", unique("email"), "{bcrypt}x", 0));
    }

    /** 없는 회원을 가리키는 로그인 수단은 저장되지 않는다. */
    @Test
    void identityMustBelongToExistingAccount() {
        assertViolates("auth_identity_account_id_fkey",
                () -> insertIdentity(UUID.randomUUID(), "EMAIL", unique("email"), "{bcrypt}x", 1));
    }

    /** 인증 목적은 ERD에 정한 코드만 들어간다. */
    @Test
    void challengeAcceptsOnlyKnownPurpose() {
        UUID accountId = insertAccount("OWNER", "ACTIVE");
        UUID identityId = insertEmailIdentity(accountId);

        for (String purpose : new String[] {"EMAIL_VERIFY", "PASSWORD_RESET", "PHONE_VERIFY",
                "NOTIFICATION_EMAIL_VERIFY"}) {
            assertThatCode(() -> insertChallenge(accountId, identityId, purpose)).doesNotThrowAnyException();
        }
        assertViolates("auth_challenge_notification_owner_check",
                () -> insertChallenge(accountId, null, "NOTIFICATION_EMAIL_VERIFY"));
        assertViolates("auth_challenge_notification_owner_check",
                () -> insertChallenge(null, identityId, "NOTIFICATION_EMAIL_VERIFY"));
        assertViolates("auth_challenge_purpose_check", () -> insertChallenge(accountId, identityId, "LOGIN"));
    }

    /** 인증 요청의 로그인 수단은 같은 요청이 가리키는 회원의 것이어야 한다(복합 외래 키). */
    @Test
    void challengeIdentityMustBelongToItsAccount() {
        UUID accountId = insertAccount("OWNER", "ACTIVE");
        insertEmailIdentity(accountId);
        UUID otherAccountId = insertAccount("INSTRUCTOR", "ACTIVE");
        UUID otherIdentityId = insertEmailIdentity(otherAccountId);

        assertViolates("auth_challenge_account_id_identity_id_fkey",
                () -> insertChallenge(accountId, otherIdentityId, "EMAIL_VERIFY"));
    }

    /** 없는 회원이나 없는 로그인 수단을 가리키는 인증 요청은 저장되지 않는다. 둘 다 비우는 것은 된다. */
    @Test
    void challengeReferencesMustExist() {
        UUID accountId = insertAccount("OWNER", "ACTIVE");

        assertViolates("auth_challenge_account_id_fkey",
                () -> insertChallenge(UUID.randomUUID(), null, "EMAIL_VERIFY"));
        assertViolates("auth_challenge_identity_id_fkey",
                () -> insertChallenge(null, UUID.randomUUID(), "EMAIL_VERIFY"));
        assertThatCode(() -> insertChallenge(accountId, null, "PHONE_VERIFY")).doesNotThrowAnyException();
        assertThatCode(() -> insertChallenge(null, null, "PHONE_VERIFY")).doesNotThrowAnyException();
    }

    /** 같은 약관의 같은 버전에 유효한 동의는 회원당 한 건이다. 철회한 뒤에는 다시 동의할 수 있다. */
    @Test
    void activeTermsAcceptanceIsUniquePerVersion() {
        UUID accountId = insertAccount("OWNER", "ACTIVE");
        UUID first = insertTermsAcceptance(accountId, "SERVICE_TERMS", "0.1");

        assertViolates("terms_acceptance_active_key", () -> insertTermsAcceptance(accountId, "SERVICE_TERMS", "0.1"));
        assertThatCode(() -> insertTermsAcceptance(accountId, "SERVICE_TERMS", "0.2")).doesNotThrowAnyException();
        assertThatCode(() -> insertTermsAcceptance(accountId, "PRIVACY_POLICY", "0.1")).doesNotThrowAnyException();

        jdbc.update("UPDATE terms_acceptance SET withdrawn_at = now() WHERE id = ?", first);
        assertThatCode(() -> insertTermsAcceptance(accountId, "SERVICE_TERMS", "0.1")).doesNotThrowAnyException();
    }

    /** 없는 회원의 약관 동의는 저장되지 않는다. */
    @Test
    void termsAcceptanceMustBelongToExistingAccount() {
        assertViolates("terms_acceptance_account_id_fkey",
                () -> insertTermsAcceptance(UUID.randomUUID(), "SERVICE_TERMS", "0.1"));
    }

    /**
     * 테이블의 칸을 "타입 NOT NULL" 모양의 글로 읽는다.
     *
     * @param table 테이블 이름
     * @return 칸 이름과 그 칸의 타입·필수 여부
     */
    private Map<String, String> columnsOf(String table) {
        Map<String, String> columns = new TreeMap<>();
        jdbc.query("SELECT column_name, data_type, is_nullable FROM information_schema.columns"
                        + " WHERE table_schema = current_schema() AND table_name = ?",
                row -> {
                    String nullability = "NO".equals(row.getString("is_nullable")) ? " NOT NULL" : "";
                    columns.put(row.getString("column_name"), row.getString("data_type") + nullability);
                }, table);
        return columns;
    }

    /**
     * 필수 칸만 채운 회원 한 줄을 넣는다.
     *
     * @param role 역할 코드
     * @param status 이용 상태 코드
     * @return 넣은 회원 ID
     */
    private UUID insertAccount(String role, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO account (id, role, status, info_version, created_at, updated_at)"
                + " VALUES (?, ?, ?, 1, now(), now())", id, role, status);
        return id;
    }

    /**
     * 회원에게 이메일 로그인 수단 한 줄을 넣는다. 자격 증명 버전은 기본값에 맡긴다.
     *
     * @param accountId 회원 ID
     * @return 넣은 로그인 수단 ID
     */
    private UUID insertEmailIdentity(UUID accountId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth_identity (id, account_id, provider, provider_subject, password_hash,"
                + " created_at) VALUES (?, ?, 'EMAIL', ?, '{bcrypt}x', now())", id, accountId, unique("email"));
        return id;
    }

    /**
     * 값을 모두 지정해 로그인 수단 한 줄을 넣는다.
     *
     * @param accountId 회원 ID
     * @param provider 로그인 공급자 코드
     * @param subject 공급자 안에서 회원을 가리키는 값
     * @param passwordHash 비밀번호 해시. 없으면 {@code null}
     * @param credentialVersion 자격 증명 버전
     */
    private void insertIdentity(UUID accountId, String provider, String subject, String passwordHash,
            int credentialVersion) {
        jdbc.update("INSERT INTO auth_identity (id, account_id, provider, provider_subject, password_hash,"
                        + " credential_version, created_at) VALUES (?, ?, ?, ?, ?, ?, now())",
                UUID.randomUUID(), accountId, provider, subject, passwordHash, credentialVersion);
    }

    /**
     * 인증 요청 한 줄을 넣는다.
     *
     * @param accountId 요청한 회원 ID. 없으면 {@code null}
     * @param identityId 대상 로그인 수단 ID. 없으면 {@code null}
     * @param purpose 인증 목적 코드
     */
    private void insertChallenge(UUID accountId, UUID identityId, String purpose) {
        jdbc.update("INSERT INTO auth_challenge (id, account_id, identity_id, purpose, target, secret_digest,"
                        + " failed_attempts, created_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, 'target', decode('00', 'hex'), 0, now(), now() + interval '1 day')",
                UUID.randomUUID(), accountId, identityId, purpose);
    }

    /**
     * 약관 동의 한 줄을 넣는다.
     *
     * @param accountId 동의한 회원 ID
     * @param type 약관 종류 코드
     * @param version 약관 버전
     * @return 넣은 약관 동의 ID
     */
    private UUID insertTermsAcceptance(UUID accountId, String type, String version) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO terms_acceptance (id, account_id, terms_type, terms_version, agreed_at)"
                + " VALUES (?, ?, ?, ?, now())", id, accountId, type, version);
        return id;
    }

    /**
     * 다른 테스트의 값과 겹치지 않는 값을 만든다. 테스트들이 같은 DB를 함께 쓰기 때문이다.
     *
     * @param prefix 값의 앞부분
     * @return 무작위 값을 붙인 문자열
     */
    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    /**
     * 저장이 지정한 이름의 DB 제약에 막히는지 확인한다.
     *
     * @param constraintName DB 제약의 이름
     * @param insertion 막혀야 하는 저장
     */
    private static void assertViolates(String constraintName, Runnable insertion) {
        assertThatThrownBy(insertion::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraintName + "\"");
    }
}
