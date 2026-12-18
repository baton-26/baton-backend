package baton.batonback.account.domain.account;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 바톤을 쓰는 한 사람이다. 회원과 그 회원의 로그인 수단을 함께 다루는 묶음(애그리거트)의 뿌리다.
 *
 * <p>가입에 필요한 상태만 담는다. 이름, 연락처, 탈퇴 시각처럼 가입할 때 비어 있는 값은
 * 그 값을 다루는 기능을 만들 때 더한다.
 */
public final class Account {

    /** 새 회원의 개인정보 버전. 상대에게 공개되는 정보를 바꿀 때 1씩 올린다. */
    private static final int INITIAL_INFO_VERSION = 1;

    private final UUID id;
    private final AccountRole role;
    private final AccountStatus status;
    private final EmailAddress email;
    private final Instant emailVerifiedAt;
    private final boolean notifyNewMatch;
    private final boolean notifyInterviewChange;
    private final boolean notifyEmail;
    private final int infoVersion;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final AuthIdentity identity;

    /**
     * @param id 회원 ID
     * @param role 회원 역할
     * @param email 알림을 받을 이메일
     * @param now 가입 시각
     * @param identity 가입할 때 고른 로그인 수단
     */
    private Account(UUID id, AccountRole role, EmailAddress email, Instant now, AuthIdentity identity) {
        this.id = Objects.requireNonNull(id, "id");
        this.role = Objects.requireNonNull(role, "role");
        this.status = AccountStatus.ACTIVE;
        this.email = Objects.requireNonNull(email, "email");
        this.emailVerifiedAt = null;
        // 알림은 모두 받는 것으로 시작한다. 회원이 알림 설정에서 끌 수 있다.
        this.notifyNewMatch = true;
        this.notifyInterviewChange = true;
        this.notifyEmail = true;
        this.infoVersion = INITIAL_INFO_VERSION;
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
        this.identity = Objects.requireNonNull(identity, "identity");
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
        Objects.requireNonNull(role, "role");
        if (!role.isSelfSignUpAllowed()) {
            // 요청의 역할 코드는 AccountRole.forSignUp이 먼저 거른다. 여기까지 오면 호출한 코드의 잘못이다.
            throw new IllegalArgumentException("직접 가입할 수 없는 역할이다: " + role);
        }
        AuthIdentity identity = AuthIdentity.newEmailIdentity(identityId, email, passwordHash, now);
        return new Account(accountId, role, email, now, identity);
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
     * @return 이메일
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
