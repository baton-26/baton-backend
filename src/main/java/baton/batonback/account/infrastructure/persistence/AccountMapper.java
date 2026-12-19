package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AuthIdentity;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordHash;

/**
 * 회원과 로그인 수단을 도메인 객체와 JPA 엔티티 사이에서 옮겨 담는다.
 */
final class AccountMapper {

    /** 인스턴스를 만들지 않는 도구 클래스다. */
    private AccountMapper() {
    }

    /** 로그인 이메일과 알림 이메일을 구분해 현재 회원을 복원한다. */
    static Account toDomain(AccountJpaEntity account, AuthIdentityJpaEntity identity) {
        PasswordHash password = identity.getPasswordHash() == null ? null : new PasswordHash(identity.getPasswordHash());
        AuthIdentity login = AuthIdentity.restore(identity.getId(), identity.getProvider(), identity.getProviderSubject(),
                password, identity.getCredentialVersion(), identity.getVerifiedAt(), identity.getCreatedAt());
        EmailAddress email = account.getEmail() == null ? null : new EmailAddress(account.getEmail());
        return Account.restore(account.getId(), account.getRole(), account.getStatus(), email,
                account.getEmailVerifiedAt(), account.isNotifyNewMatch(), account.isNotifyInterviewChange(),
                account.isNotifyEmail(), account.getInfoVersion(), account.getCreatedAt(), account.getUpdatedAt(), login);
    }

    /**
     * 회원을 {@code account} 테이블의 줄로 옮긴다.
     *
     * @param account 회원
     * @return 저장할 회원 엔티티
     */
    static AccountJpaEntity toAccountEntity(Account account) {
        String email = account.email() == null ? null : account.email().value();
        return new AccountJpaEntity(account.id(), account.role(), account.status(), email,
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
