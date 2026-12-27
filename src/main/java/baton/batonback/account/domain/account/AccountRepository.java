package baton.batonback.account.domain.account;

import baton.batonback.shared.BusinessException;

import java.util.Optional;
import java.util.UUID;

/**
 * 회원과 그 로그인 수단을 저장하고 찾는 저장소다. 구현은 {@code infrastructure/persistence}에 둔다.
 */
public interface AccountRepository {

    /**
     * 이 이메일을 로그인에 쓰는 회원이 이미 있는지 확인한다. 인증을 마치지 않은 가입도 포함한다.
     *
     * @param email 로그인 이메일
     * @return 이미 있으면 {@code true}
     */
    boolean existsByLoginEmail(EmailAddress email);

    /** 일회성 요청이 가리키는 로그인 수단을 먼저 잠그고 해당 회원을 불러온다. */
    Optional<Account> lockForChallenge(UUID challengeId);

    /** 잠근 로그인 수단의 비밀번호와 자격 버전만 저장한다. */
    void savePassword(Account account);

    /** 본인 탈퇴 확인에는 로그인한 회원의 이메일 로그인 수단만 잠근다. */
    Optional<Account> lockEmailIdentity(UUID accountId);

    /** 인증 완료와 같은 순서로 로그인 수단을 잠근 뒤 재발송할 회원을 불러온다. */
    Optional<Account> lockByLoginEmail(EmailAddress email);

    /** 서버가 확인한 제공자와 회원 번호로만 조회한다. 제한된 회원도 조회해야 재가입을 막을 수 있다. */
    Optional<Account> lockBySocialIdentity(SocialIdentity identity);

    /** 인증한 로그인 수단과 회원의 이메일 확인 시각만 반영한다. */
    void saveEmailVerification(Account account);

    /**
     * 새 회원과 로그인 수단을 함께 저장한다.
     *
     * <p>두 요청이 같은 이메일로 동시에 가입하면 {@link #existsByLoginEmail}이 둘 다 "없음"으로 답할 수 있다.
     * 이때는 DB의 고유 제약이 나중 저장을 막고, 이 메서드가 그것을 "이미 가입된 이메일" 오류로 바꾼다.
     *
     * @param account 새 회원
     * @throws BusinessException 같은 로그인 이메일의 회원이 이미 저장돼 있을 때
     *         ({@code ACCOUNT_EMAIL_ALREADY_REGISTERED})
     */
    void add(Account account);
}
