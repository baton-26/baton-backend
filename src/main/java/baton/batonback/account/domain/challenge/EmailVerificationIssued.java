package baton.batonback.account.domain.challenge;

import java.util.Objects;
import java.util.UUID;

/**
 * 이메일 인증 요청을 발급했음을 알리는 이벤트다. 같은 모듈 안에서 인증 메일을 보내는 코드가 받는다.
 *
 * <p>토큰 원문은 DB에 저장하지 않으므로 이 이벤트로만 전달된다. 그래서 이벤트를 DB나 메시지 큐에
 * 저장하지 않고 메모리에서 바로 넘긴다. 나머지 값은 받는 쪽이 저장된 인증 요청에서 읽는다.
 *
 * @param challengeId 발급한 인증 요청 ID
 * @param secret 메일에 넣을 일회성 비밀값
 */
public record EmailVerificationIssued(UUID challengeId, OneTimeSecret secret) {

    /**
     * 빠진 값이 없는지 확인한다.
     *
     * @param challengeId 발급한 인증 요청 ID
     * @param secret 메일에 넣을 일회성 비밀값
     */
    public EmailVerificationIssued {
        Objects.requireNonNull(challengeId, "challengeId");
        Objects.requireNonNull(secret, "secret");
    }
}
