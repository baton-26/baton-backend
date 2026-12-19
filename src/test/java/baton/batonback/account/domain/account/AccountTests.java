package baton.batonback.account.domain.account;

import baton.batonback.account.domain.InvalidValueException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 이메일 가입으로 만드는 회원의 처음 상태와 가입할 수 있는 역할을 DB 없이 검사한다.
 */
class AccountTests {

    private static final Instant NOW = Instant.parse("2026-12-18T09:00:00Z");
    private static final EmailAddress EMAIL = new EmailAddress("owner@example.com");
    private static final PasswordHash HASH = new PasswordHash("{bcrypt}hash");

    /** 새 회원은 이용 상태가 정상이고, 이메일은 아직 확인 전이며, 알림은 모두 받는다. */
    @Test
    void newAccountStartsActiveAndUnverified() {
        UUID accountId = UUID.randomUUID();

        Account account = Account.signUpWithEmail(accountId, UUID.randomUUID(), AccountRole.OWNER, EMAIL, HASH, NOW);

        assertThat(account.id()).isEqualTo(accountId);
        assertThat(account.role()).isEqualTo(AccountRole.OWNER);
        assertThat(account.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(account.email()).isEqualTo(EMAIL);
        assertThat(account.emailVerifiedAt()).isNull();
        assertThat(account.notifyNewMatch()).isTrue();
        assertThat(account.notifyInterviewChange()).isTrue();
        assertThat(account.notifyEmail()).isTrue();
        assertThat(account.infoVersion()).isEqualTo(1);
        assertThat(account.createdAt()).isEqualTo(NOW);
        assertThat(account.updatedAt()).isEqualTo(NOW);
    }

    /** 로그인 수단은 이메일 방식이고, 로그인 이메일과 비밀번호 해시를 가지며, 아직 인증 전이다. */
    @Test
    void newAccountHasUnverifiedEmailIdentity() {
        UUID identityId = UUID.randomUUID();

        AuthIdentity identity = Account.signUpWithEmail(UUID.randomUUID(), identityId, AccountRole.INSTRUCTOR, EMAIL,
                HASH, NOW).identity();

        assertThat(identity.id()).isEqualTo(identityId);
        assertThat(identity.provider()).isEqualTo(AuthProvider.EMAIL);
        assertThat(identity.providerSubject()).isEqualTo("owner@example.com");
        assertThat(identity.passwordHash()).isEqualTo(HASH);
        assertThat(identity.credentialVersion()).isEqualTo(1);
        assertThat(identity.verifiedAt()).isNull();
        assertThat(identity.isVerified()).isFalse();
        assertThat(identity.createdAt()).isEqualTo(NOW);
    }

    /** 원장과 강사만 가입 요청의 역할 코드로 받는다. */
    @Test
    void acceptsOwnerAndInstructorForSignUp() {
        assertThat(AccountRole.forSignUp("OWNER")).isEqualTo(AccountRole.OWNER);
        assertThat(AccountRole.forSignUp("INSTRUCTOR")).isEqualTo(AccountRole.INSTRUCTOR);
    }

    /** 운영자, 모르는 코드, 대소문자가 다른 코드, 빈 값은 가입 역할로 받지 않는다. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"OPERATOR", "ADMIN", "owner", " OWNER", ""})
    void rejectsOtherRolesForSignUp(String code) {
        assertThatThrownBy(() -> AccountRole.forSignUp(code))
                .isInstanceOfSatisfying(InvalidValueException.class,
                        exception -> assertThat(exception.code()).isEqualTo("UNSUPPORTED_ROLE"));
    }

    /** 역할 코드 검사를 건너뛰고 운영자로 가입시키려는 코드는 회원을 만들지 못한다. */
    @Test
    void refusesToCreateOperatorBySignUp() {
        assertThatThrownBy(() -> Account.signUpWithEmail(UUID.randomUUID(), UUID.randomUUID(), AccountRole.OPERATOR,
                EMAIL, HASH, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 로그에 비밀번호 해시가 찍히지 않도록 문자열로 바꾸면 값을 가린다. */
    @Test
    void passwordHashHidesValueInToString() {
        assertThat(HASH.toString()).doesNotContain("bcrypt").doesNotContain("hash");
    }
}
