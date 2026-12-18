package baton.batonback.account.web;

import java.util.UUID;

/**
 * 가입에 성공했을 때의 응답이다.
 *
 * @param id 새로 만든 회원 ID
 */
record SignUpResponse(UUID id) {
}
