package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AuthIdentity;
import baton.batonback.account.domain.account.PasswordHash;

/**
 * 회원 도메인 객체를 JPA 엔티티로 옮겨 담는다.
 *
 * <p>지금은 가입(새 줄 저장)만 있어 한 방향만 둔다. DB에서 읽어 도메인 객체로 옮기는 방향은
 * 회원을 불러와 고치는 기능을 만들 때 더한다.
 */
final class AccountMapper {

    /** 인스턴스를 만들지 않는 도구 클래스다. */
    private AccountMapper() {
    }

    /**
     * 회원을 {@code account} 테이블의 줄로 옮긴다.
     *
     * @param account 회원
     * @return 저장할 회원 엔티티
     */
    static AccountJpaEntity toAccountEntity(Account account) {
        return new AccountJpaEntity(account.id(), account.role(), account.status(), account.email().value(),
                account.emailVerifiedAt(), account.notifyNewMatch(), account.notifyInterviewChange(),
                account.notifyEmail(), account.infoVersion(), account.createdAt(), account.updatedAt());
    }

    /**
     * 회원의 로그인 수단을 {@code auth_identity} 테이블의 줄로 옮긴다.
     *
     * @param account 로그인 수단을 가진 회원
     * @return 저장할 로그인 수단 엔티티
     */
    static AuthIdentityJpaEntity toIdentityEntity(Account account) {
        AuthIdentity identity = account.identity();
        PasswordHash passwordHash = identity.passwordHash();
        return new AuthIdentityJpaEntity(identity.id(), account.id(), identity.provider(),
                identity.providerSubject(), passwordHash == null ? null : passwordHash.value(),
                identity.credentialVersion(), identity.verifiedAt(), identity.createdAt());
    }
}
