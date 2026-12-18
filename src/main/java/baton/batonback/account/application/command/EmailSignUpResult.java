package baton.batonback.account.application.command;

import java.util.UUID;

/**
 * 이메일 가입을 처리한 결과다.
 *
 * @param accountId 새로 만든 회원 ID
 */
public record EmailSignUpResult(UUID accountId) {
}
