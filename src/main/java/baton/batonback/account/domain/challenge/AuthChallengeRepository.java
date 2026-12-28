package baton.batonback.account.domain.challenge;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 일회성 인증 요청을 저장하고 찾는 저장소다. 구현은 {@code infrastructure/persistence}에 둔다.
 */
public interface AuthChallengeRepository {

    /**
     * 새 인증 요청을 저장한다.
     *
     * @param challenge 새 인증 요청
     */
    void add(AuthChallenge challenge);

    /**
     * ID로 인증 요청을 찾는다.
     *
     * @param id 인증 요청 ID
     * @return 인증 요청. 없으면 빈 값
     */
    Optional<AuthChallenge> findById(UUID id);

    /** 로그인 수단을 잠근 후 현재 인증 요청을 잠그고 최신 상태로 읽는다. */
    Optional<AuthChallenge> lockById(UUID id);

    /** 새 알림 주소를 발급할 때 같은 로그인 수단의 이전 알림 주소 요청만 닫는다. */
    void invalidateNotificationEmails(UUID identityId, Instant now);

    /** 검증을 마친 요청을 소비하고 같은 로그인 수단의 같은 목적의 다른 요청도 닫는다. */
    void saveConsumption(AuthChallenge consumed);
}
