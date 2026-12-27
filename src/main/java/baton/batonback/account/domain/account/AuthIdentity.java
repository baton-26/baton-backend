package baton.batonback.account.domain.account;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 회원이 가입할 때 고른 로그인 수단 한 건이다. 회원({@link Account})에 딸려 있어 회원을 통해서만 만든다.
 *
 * <p>첫 버전에서는 회원 한 명이 로그인 수단을 하나만 가진다.
 */
public final class AuthIdentity {

    /** 새 로그인 수단의 자격 증명 버전. 비밀번호를 바꿀 때만 1씩 올린다. */
    private static final int INITIAL_CREDENTIAL_VERSION = 1;

    private final UUID id;
    private final AuthProvider provider;
    private final String providerSubject;
    private PasswordHash passwordHash;
    private int credentialVersion;
    private Instant verifiedAt;
    private final Instant createdAt;

    /** 비밀번호가 바뀔 때만 기존 기기의 자격 증명을 전부 만료시킨다. */
    void replacePassword(PasswordHash replacement) {
        passwordHash = Objects.requireNonNull(replacement);
        credentialVersion = Math.incrementExact(credentialVersion);
    }

    /**
     * @param id 로그인 수단 ID
     * @param provider 로그인 공급자
     * @param providerSubject 공급자 안에서 회원을 가리키는 값. 이메일 로그인은 로그인 이메일
     * @param passwordHash 비밀번호 해시. 소셜 로그인은 {@code null}
     * @param credentialVersion 자격 증명 버전
     * @param verifiedAt 인증 완료 시각. 아직 인증하지 않았으면 {@code null}
     * @param createdAt 등록 시각
     */
    private AuthIdentity(UUID id, AuthProvider provider, String providerSubject, PasswordHash passwordHash,
            int credentialVersion, Instant verifiedAt, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.providerSubject = Objects.requireNonNull(providerSubject, "providerSubject");
        this.passwordHash = passwordHash;
        this.credentialVersion = credentialVersion;
        this.verifiedAt = verifiedAt;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /**
     * 이메일과 비밀번호로 로그인하는 수단을 새로 만든다. 이메일 소유를 확인하기 전이므로 미인증 상태다.
     *
     * @param id 새 로그인 수단 ID
     * @param email 로그인에 쓸 이메일
     * @param passwordHash 비밀번호 해시
     * @param now 등록 시각
     * @return 미인증 상태의 이메일 로그인 수단
     */
    static AuthIdentity newEmailIdentity(UUID id, EmailAddress email, PasswordHash passwordHash, Instant now) {
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(passwordHash, "passwordHash");
        return new AuthIdentity(id, AuthProvider.EMAIL, email.value(), passwordHash,
                INITIAL_CREDENTIAL_VERSION, null, now);
    }

    /** 서버에서 신원을 확인한 시각을 기록한다. 제공자 비밀번호와 외부 토큰은 저장하지 않는다. */
    static AuthIdentity newSocialIdentity(UUID id, SocialIdentity identity, Instant now) {
        return new AuthIdentity(id, identity.provider(), identity.subject(), null,
                INITIAL_CREDENTIAL_VERSION, now, now);
    }

    /** 저장된 로그인 수단을 인증 시각과 자격 증명 버전을 포함해 복원한다. */
    public static AuthIdentity restore(UUID id, AuthProvider provider, String providerSubject,
            PasswordHash passwordHash, int credentialVersion, Instant verifiedAt, Instant createdAt) {
        return new AuthIdentity(id, provider, providerSubject, passwordHash, credentialVersion, verifiedAt, createdAt);
    }

    /** 회원이 이메일 소유를 확인한 시각을 기록한다. 비밀번호 버전은 바뀌지 않는다. */
    void markVerified(Instant now) {
        verifiedAt = Objects.requireNonNull(now, "now");
    }

    /**
     * 로그인 수단 ID를 반환한다.
     *
     * @return 로그인 수단 ID
     */
    public UUID id() {
        return id;
    }

    /**
     * 로그인 공급자를 반환한다.
     *
     * @return 로그인 공급자
     */
    public AuthProvider provider() {
        return provider;
    }

    /**
     * 공급자 안에서 회원을 가리키는 값을 반환한다.
     *
     * @return 이메일 로그인은 로그인 이메일
     */
    public String providerSubject() {
        return providerSubject;
    }

    /**
     * 비밀번호 해시를 반환한다.
     *
     * @return 비밀번호 해시. 소셜 로그인은 {@code null}
     */
    public PasswordHash passwordHash() {
        return passwordHash;
    }

    /**
     * 자격 증명 버전을 반환한다.
     *
     * @return 1 이상의 값
     */
    public int credentialVersion() {
        return credentialVersion;
    }

    /**
     * 인증 완료 시각을 반환한다.
     *
     * @return 인증 완료 시각. 아직 인증하지 않았으면 {@code null}
     */
    public Instant verifiedAt() {
        return verifiedAt;
    }

    /**
     * 등록 시각을 반환한다.
     *
     * @return 등록 시각
     */
    public Instant createdAt() {
        return createdAt;
    }

    /**
     * 이메일 소유 확인 같은 인증을 마쳤는지 알려 준다.
     *
     * @return 인증을 마쳤으면 {@code true}
     */
    public boolean isVerified() {
        return verifiedAt != null;
    }
}
