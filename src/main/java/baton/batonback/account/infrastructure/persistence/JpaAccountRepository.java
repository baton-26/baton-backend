package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.SocialIdentity;
import baton.batonback.shared.BusinessException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.TypedQuery;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/**
 * 회원과 로그인 수단을 JPA로 저장하고 찾는다.
 */
@Repository
class JpaAccountRepository implements AccountRepository {

    /** 같은 공급자의 같은 식별자로 두 번 가입하지 못하게 하는 고유 제약의 이름이다. */
    private static final String LOGIN_SUBJECT_UNIQUE = "auth_identity_provider_provider_subject_key";

    private final EntityManager entityManager;

    /**
     * @param entityManager JPA 저장·조회 창구
     */
    JpaAccountRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** {@inheritDoc} */
    @Override
    public boolean existsByLoginEmail(EmailAddress email) {
        Long count = entityManager.createQuery(
                        "select count(i) from AuthIdentityJpaEntity i"
                                + " where i.provider = :provider and i.providerSubject = :subject",
                        Long.class)
                .setParameter("provider", AuthProvider.EMAIL)
                .setParameter("subject", email.value())
                .getSingleResult();
        return count > 0;
    }

    /** {@inheritDoc} */
    @Override
    public void savePassword(Account account) {
        var identity = account.identity();
        entityManager.find(AuthIdentityJpaEntity.class, identity.id())
                .updatePassword(identity.passwordHash().value(), identity.credentialVersion());
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Account> lockForChallenge(UUID challengeId) {
        // 여기서는 요청의 ID로 로그인 수단만 찾는다. 요청 본문은 잠금을 얻은 뒤에 읽어야 한다.
        return lockAndLoad(entityManager.createQuery("""
                select i from AuthIdentityJpaEntity i
                where i.id = (select c.identityId from AuthChallengeJpaEntity c where c.id = :challengeId)
                """, AuthIdentityJpaEntity.class)
                .setParameter("challengeId", challengeId));
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Account> lockByLoginEmail(EmailAddress email) {
        return lockAndLoad(entityManager.createQuery("""
                select i from AuthIdentityJpaEntity i
                where i.provider = :provider and i.providerSubject = :email
                """, AuthIdentityJpaEntity.class)
                .setParameter("provider", AuthProvider.EMAIL)
                .setParameter("email", email.value()));
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Account> lockBySocialIdentity(SocialIdentity identity) {
        return lockAndLoad(entityManager.createQuery("""
                select i from AuthIdentityJpaEntity i
                where i.provider = :provider and i.providerSubject = :subject
                """, AuthIdentityJpaEntity.class)
                .setParameter("provider", identity.provider())
                .setParameter("subject", identity.subject()));
    }

    /** 본인의 소셜 로그인 수단만 조회한다. */
    private TypedQuery<AuthIdentityJpaEntity> socialIdentity(UUID accountId) {
        return entityManager.createQuery("""
                select i from AuthIdentityJpaEntity i where i.accountId=:id and i.provider<>:email
                """, AuthIdentityJpaEntity.class)
                .setParameter("id", accountId).setParameter("email", AuthProvider.EMAIL);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Account> findSocialMember(UUID accountId) {
        return Optional.ofNullable(socialIdentity(accountId).getSingleResultOrNull())
                .map(identity -> AccountMapper.toDomain(entityManager.find(AccountJpaEntity.class, accountId), identity));
    }

    /** 발송 한도를 검사하기 전에 읽은 회원도 잠금 후 최신 상태로 다시 읽는다. */
    @Override
    public Optional<Account> lockSocialMember(UUID accountId) {
        var identity = socialIdentity(accountId).setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull();
        if (identity == null) return Optional.empty();
        var account = entityManager.find(AccountJpaEntity.class, accountId);
        entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(AccountMapper.toDomain(account, identity));
    }

    /** {@inheritDoc} */
    @Override
    public void saveNotificationEmail(Account account) {
        entityManager.find(AccountJpaEntity.class, account.id())
                .updateNotificationEmail(account.email().value(), account.emailVerifiedAt());
    }

    /** 탈퇴 요청 본문에서 받은 이메일로 계정을 조회하지 않는다. */
    @Override
    public Optional<Account> lockEmailIdentity(UUID accountId) {
        return lockAndLoad(entityManager.createQuery("""
                select i from AuthIdentityJpaEntity i where i.accountId=:id and i.provider=:provider
                """, AuthIdentityJpaEntity.class).setParameter("id", accountId)
                .setParameter("provider", AuthProvider.EMAIL));
    }

    /** 서로 다른 링크의 동시 인증과 재발송을 모두 하나의 로그인 수단 기준으로 직렬화한다. */
    private Optional<Account> lockAndLoad(TypedQuery<AuthIdentityJpaEntity> query) {
        AuthIdentityJpaEntity identity = query.setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull();
        if (identity == null) {
            return Optional.empty();
        }
        AccountJpaEntity account = entityManager.find(AccountJpaEntity.class, identity.getAccountId());
        return Optional.of(AccountMapper.toDomain(account, identity));
    }

    /** {@inheritDoc} */
    @Override
    public void saveEmailVerification(Account account) {
        // 같은 트랜잭션에서 읽은 엔티티에 반영해 @Version과 회원의 나머지 칸을 보존한다.
        entityManager.find(AuthIdentityJpaEntity.class, account.identity().id())
                .updateVerifiedAt(account.identity().verifiedAt());
        entityManager.find(AccountJpaEntity.class, account.id())
                .updateEmailVerification(account.emailVerifiedAt(), account.updatedAt());
    }

    /**
     * {@inheritDoc}
     *
     * <p>저장을 바로 DB에 보내(flush) 고유 제약 위반을 이 자리에서 알아낸다. 미뤄 두면 커밋할 때
     * 터져서 어느 저장이 원인인지 가리기 어렵다.
     */
    @Override
    public void add(Account account) {
        // 로그인 수단이 회원을 외래 키로 가리키므로 회원을 먼저 저장한다.
        entityManager.persist(AccountMapper.toAccountEntity(account));
        entityManager.persist(AccountMapper.toIdentityEntity(account));
        try {
            entityManager.flush();
        } catch (PersistenceException exception) {
            if (violates(exception, LOGIN_SUBJECT_UNIQUE)) {
                throw new BusinessException(account.identity().provider() == AuthProvider.EMAIL
                        ? AccountErrorCode.ACCOUNT_EMAIL_ALREADY_REGISTERED
                        : AccountErrorCode.ACCOUNT_SOCIAL_ALREADY_REGISTERED);
            }
            throw exception;
        }
    }

    /**
     * 예외의 원인을 따라가며 지정한 DB 제약을 어긴 오류인지 확인한다.
     *
     * @param error 저장하다 난 예외
     * @param constraintName DB 제약의 이름
     * @return 그 제약을 어긴 오류이면 {@code true}
     */
    private static boolean violates(Throwable error, String constraintName) {
        Throwable cause = error;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation
                    && constraintName.equals(violation.getConstraintName())) {
                return true;
            }
            // 원인이 자기 자신을 가리키는 예외에서 끝없이 돌지 않게 한다.
            cause = cause.getCause() == cause ? null : cause.getCause();
        }
        return false;
    }
}
