package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.shared.BusinessException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Repository;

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
                throw new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_ALREADY_REGISTERED);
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
