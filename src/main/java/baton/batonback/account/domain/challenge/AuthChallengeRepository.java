package baton.batonback.account.domain.challenge;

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
}
