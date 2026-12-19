package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.challenge.OneTimeSecret;

import baton.batonback.account.domain.challenge.ChallengePurpose;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 이메일 인증 메일 한 통을 만드는 데 필요한 값이다.
 *
 * <p>인증 링크는 인증 요청 ID와 토큰 원문으로 만든다. 받는 주소와 토큰은 로그에 남기지 않는다.
 *
 * @param challengeId 인증 요청 ID
 * @param recipient 받는 사람의 이메일
 * @param secret 링크에 넣을 일회성 비밀값
 * @param expiresAt 링크가 만료되는 시각
     * @param purpose 메일로 전달할 링크의 목적
 */
public record EmailVerificationMail(UUID challengeId, EmailAddress recipient, OneTimeSecret secret,
        Instant expiresAt, ChallengePurpose purpose) {

    /**
     * 빠진 값이 없는지 확인한다.
     *
     * @param challengeId 인증 요청 ID
     * @param recipient 받는 사람의 이메일
     * @param secret 링크에 넣을 일회성 비밀값
     * @param expiresAt 링크가 만료되는 시각
     * @param purpose 메일로 전달할 링크의 목적
     */
    public EmailVerificationMail {
        Objects.requireNonNull(challengeId, "challengeId");
        Objects.requireNonNull(recipient, "recipient");
        Objects.requireNonNull(secret, "secret");
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }
}
