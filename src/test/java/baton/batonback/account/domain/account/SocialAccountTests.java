package baton.batonback.account.domain.account;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 소셜 신원 확인, 이메일 소유 확인, 가입 가능 역할을 구분한다. */
class SocialAccountTests {

    /** 제공자의 회원 번호를 보존하고 소셜 회원에게 비밀번호 기능을 열지 않는다. */
    @Test
    void verifiedSocialLoginDoesNotVerifyMailbox() {
        var email = new EmailAddress("social@example.invalid");
        var identity = new SocialIdentity(AuthProvider.NAVER, "Subject-AbC", email, false);
        var now = Instant.now();
        var account = Account.signUpWithSocial(UUID.randomUUID(), UUID.randomUUID(), AccountRole.OWNER, identity, now);
        assertThat(account.identity().providerSubject()).isEqualTo("Subject-AbC");
        assertThat(account.identity().provider()).isEqualTo(AuthProvider.NAVER);
        assertThat(account.identity().credentialVersion()).isEqualTo(1);
        assertThat(account.identity().passwordHash()).isNull();
        assertThat(account.identity().verifiedAt()).isEqualTo(now);
        assertThat(account.email()).isEqualTo(email);
        assertThat(account.emailVerifiedAt()).isNull();
        assertThat(account.canVerifyEmail()).isFalse();
        assertThat(account.canResetPassword()).isFalse();
        assertThat(identity.toString()).doesNotContain(identity.subject(), email.value());
    }

    /** 제공자 정보가 불완전하거나 공개 가입할 수 없는 역할이면 도메인에서도 거절한다. */
    @Test
    void rejectsInconsistentIdentityAndPrivilegedRole() {
        assertThatThrownBy(() -> new SocialIdentity(AuthProvider.EMAIL, "id", null, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SocialIdentity(AuthProvider.KAKAO, " ", null, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SocialIdentity(AuthProvider.GOOGLE, "id", null, true))
                .isInstanceOf(IllegalArgumentException.class);
        var identity = new SocialIdentity(AuthProvider.KAKAO, "member", null, false);
        assertThatThrownBy(() -> Account.signUpWithSocial(UUID.randomUUID(), UUID.randomUUID(),
                AccountRole.OPERATOR, identity, Instant.now())).isInstanceOf(IllegalArgumentException.class);
    }
}
