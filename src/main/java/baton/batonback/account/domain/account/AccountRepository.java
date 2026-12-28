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

    /** 본인의 소셜 수단과 현재 알림 주소를 조회한다. */
    Optional<Account> findSocialMember(UUID accountId);

    /** 소셜 수단과 회원을 차례로 잠가 주소 교체와 탈퇴를 직렬화한다. */
    Optional<Account> lockSocialMember(UUID accountId);

    /** 로그인 수단을 수정하지 않고 회원의 알림 주소와 확인 시각만 저장한다. */
    void saveNotificationEmail(Account account);

    /** 인증한 로그인 수단과 회원의 이메일 확인 시각만 반영한다. */
    void saveEmailVerification(Account account);

    /**
     * 새 회원과 로그인 수단을 함께 저장한다.
     *
     * <p>같은 제공자와 회원 번호로 동시에 가입하면 고유 제약이 나중 저장을 막는다.
     *
     * @param account 새 회원
     * @throws BusinessException 이메일 또는 소셜 로그인 수단이 이미 등록된 경우
     */
    void add(Account account);
}
