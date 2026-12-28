package baton.batonback.account.domain.account;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.shared.BusinessException;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 바톤을 쓰는 한 사람이다. 회원과 그 회원의 로그인 수단을 함께 다루는 묶음(애그리거트)의 뿌리다.
 *
 * <p>가입과 이메일 인증에 필요한 상태만 담는다. 이름, 연락처, 탈퇴 시각처럼 가입할 때 비어 있는 값은
 * 그 값을 다루는 기능을 만들 때 더한다.
 */
public final class Account {

    /** 새 회원의 개인정보 버전. 상대에게 공개되는 정보를 바꿀 때 1씩 올린다. */
    private static final int INITIAL_INFO_VERSION = 1;

    private final UUID id;
    private final AccountRole role;
    private final AccountStatus status;
    private EmailAddress email;
    private Instant emailVerifiedAt;
    private final boolean notifyNewMatch;
    private final boolean notifyInterviewChange;
    private final boolean notifyEmail;
    private final int infoVersion;
    private final Instant createdAt;
    private Instant updatedAt;
    private final AuthIdentity identity;

    /** 인증된 이메일 로그인만 비밀번호 재설정을 허용한다. */
    public boolean canResetPassword() {
        return status == AccountStatus.ACTIVE && identity.provider() == AuthProvider.EMAIL && identity.isVerified();
    }

    /** 가입과 소셜 연결을 거치지 않고 새로운 로그인 수단을 만들 수 없다. */
    public void resetPassword(PasswordHash hash) {
        if (!canResetPassword()) {
            throw new BusinessException(AccountErrorCode.AUTH_RESET_INVALID);
        }
        identity.replacePassword(hash);
    }

    /** 가입 시 정한 값이나 저장소에서 읽은 상태로 회원과 로그인 수단을 함께 구성한다. */
    private Account(UUID id, AccountRole role, AccountStatus status, EmailAddress email, Instant emailVerifiedAt,
            boolean notifyNewMatch, boolean notifyInterviewChange, boolean notifyEmail, int infoVersion,
            Instant createdAt, Instant updatedAt, AuthIdentity identity) {
        this.id = Objects.requireNonNull(id, "id");
        this.role = Objects.requireNonNull(role, "role");
        this.status = Objects.requireNonNull(status, "status");
        this.email = email;
        this.emailVerifiedAt = emailVerifiedAt;
        this.notifyNewMatch = notifyNewMatch;
        this.notifyInterviewChange = notifyInterviewChange;
        this.notifyEmail = notifyEmail;
        this.infoVersion = infoVersion;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.identity = Objects.requireNonNull(identity, "identity");
    }

    /** 가입 기본값을 다시 적용하지 않고 현재 회원 상태와 알림 설정을 복원한다. */
    public static Account restore(UUID id, AccountRole role, AccountStatus status, EmailAddress email,
            Instant emailVerifiedAt, boolean notifyNewMatch, boolean notifyInterviewChange, boolean notifyEmail,
            int infoVersion, Instant createdAt, Instant updatedAt, AuthIdentity identity) {
        return new Account(id, role, status, email, emailVerifiedAt, notifyNewMatch, notifyInterviewChange,
                notifyEmail, infoVersion, createdAt, updatedAt, identity);
    }

    /**
     * 이메일과 비밀번호로 가입하는 새 회원을 만든다.
     *
     * <p>이용 상태는 정상이지만 이메일 소유를 확인하기 전이라 로그인 수단은 미인증이다.
     * 로그인 이메일을 알림용 이메일로도 쓴다.
     *
     * @param accountId 새 회원 ID
     * @param identityId 새 로그인 수단 ID
     * @param role 회원 역할. 원장 또는 강사만 받는다
     * @param email 로그인에 쓸 이메일
     * @param passwordHash 비밀번호 해시
     * @param now 가입 시각
     * @return 이메일 미인증 상태의 새 회원
     * @throws IllegalArgumentException 직접 가입할 수 없는 역할일 때
     */
    public static Account signUpWithEmail(UUID accountId, UUID identityId, AccountRole role, EmailAddress email,
            PasswordHash passwordHash, Instant now) {
        AuthIdentity identity = AuthIdentity.newEmailIdentity(identityId, email, passwordHash, now);
        return register(accountId, role, identity, email, null, now);
    }

    /** 소셜 신원을 확인해도 제공자가 이메일 소유를 확인하지 않았다면 알림 주소는 미인증이다. */
    public static Account signUpWithSocial(UUID accountId, UUID identityId, AccountRole role,
            SocialIdentity social, Instant now) {
        AuthIdentity identity = AuthIdentity.newSocialIdentity(identityId, social, now);
        Instant addressVerifiedAt = social.emailVerified() ? now : null;
        return register(accountId, role, identity, social.email(), addressVerifiedAt, now);
    }

    /** 모든 공개 가입에 같은 역할 제한과 알림 초기 설정을 적용한다. */
    private static Account register(UUID accountId, AccountRole role, AuthIdentity identity, EmailAddress email,
            Instant emailVerifiedAt, Instant now) {
        if (!Objects.requireNonNull(role, "role").isSelfSignUpAllowed()) {
            throw new IllegalArgumentException("직접 가입할 수 없는 역할이다: " + role);
        }
        return new Account(accountId, role, AccountStatus.ACTIVE, email, emailVerifiedAt, true, true, true,
                INITIAL_INFO_VERSION, now, now, identity);
    }

    /** 알림 주소 확인과 소셜 탈퇴는 이용 중인 원장·강사의 인증된 소셜 수단으로만 진행한다. */
    public boolean isActiveSocialMember() {
        return status == AccountStatus.ACTIVE && role.isSelfSignUpAllowed()
                && identity.provider() != AuthProvider.EMAIL && identity.isVerified();
    }

    /** 제공자와 앱별 회원 번호가 모두 같아야 한다. 같은 이메일로는 본인임을 판단하지 않는다. */
    public boolean matchesSocialIdentity(SocialIdentity verified) {
        return isActiveSocialMember() && identity.provider() == verified.provider()
                && identity.providerSubject().equals(verified.subject());
    }

    /** 소유 확인에 성공한 수신 주소만 교체한다. 로그인 수단과 공개 정보 버전은 유지한다. */
    public void verifyNotificationEmail(EmailAddress verified, Instant now) {
        if (!isActiveSocialMember()) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID);
        }
        email = Objects.requireNonNull(verified);
        emailVerifiedAt = Objects.requireNonNull(now);
        updatedAt = now;
    }

    /** 인증과 재발송은 이용 중인 회원의 미인증 이메일 로그인 수단에만 허용한다. */
    public boolean canVerifyEmail() {
        return status == AccountStatus.ACTIVE && identity.provider() == AuthProvider.EMAIL && !identity.isVerified();
    }

    /** 링크를 검증한 뒤 로그인 이메일을 인증한다. 알림 주소까지 같을 때만 그 주소도 인증한다. */
    public void verifyEmail(Instant now) {
        if (!canVerifyEmail()) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_VERIFICATION_INVALID);
        }
        identity.markVerified(now);
        if (email != null && email.value().equals(identity.providerSubject()) && emailVerifiedAt == null) {
            emailVerifiedAt = now;
            updatedAt = now;
        }
    }

    /**
     * 회원 ID를 반환한다.
     *
     * @return 회원 ID
     */
    public UUID id() {
        return id;
    }

    /**
     * 회원 역할을 반환한다.
     *
     * @return 회원 역할
     */
    public AccountRole role() {
        return role;
    }

    /**
     * 이용 상태를 반환한다.
     *
     * @return 이용 상태
     */
    public AccountStatus status() {
        return status;
    }

    /**
     * 알림을 받을 이메일을 반환한다.
     *
     * @return 이메일. 알림 주소를 등록하지 않으면 {@code null}
     */
    public EmailAddress email() {
        return email;
    }

    /**
     * 이메일 확인 시각을 반환한다.
     *
     * @return 이메일 확인 시각. 아직 확인하지 않았으면 {@code null}
     */
    public Instant emailVerifiedAt() {
        return emailVerifiedAt;
    }

    /**
     * 새 추천 알림을 받는지 알려 준다.
     *
     * @return 받으면 {@code true}
     */
    public boolean notifyNewMatch() {
        return notifyNewMatch;
    }

    /**
     * 면접 일정 변경 알림을 받는지 알려 준다.
     *
     * @return 받으면 {@code true}
     */
    public boolean notifyInterviewChange() {
        return notifyInterviewChange;
    }

    /**
     * 이메일로 알림을 받는지 알려 준다.
     *
     * @return 받으면 {@code true}
     */
    public boolean notifyEmail() {
        return notifyEmail;
    }

    /**
     * 개인정보 버전을 반환한다.
     *
     * @return 1 이상의 값
     */
    public int infoVersion() {
        return infoVersion;
    }

    /**
     * 가입 시각을 반환한다.
     *
     * @return 가입 시각
     */
    public Instant createdAt() {
        return createdAt;
    }

    /**
     * 마지막 변경 시각을 반환한다.
     *
     * @return 변경 시각
     */
    public Instant updatedAt() {
        return updatedAt;
    }

    /**
     * 가입할 때 고른 로그인 수단을 반환한다.
     *
     * @return 로그인 수단
     */
    public AuthIdentity identity() {
        return identity;
    }
}
