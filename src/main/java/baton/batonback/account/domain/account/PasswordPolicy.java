package baton.batonback.account.domain.account;

import baton.batonback.account.domain.InvalidValueException;

import java.nio.charset.StandardCharsets;

/**
 * 비밀번호로 쓸 수 있는 값의 규칙이다.
 *
 * <p>8자 이상이면 되고 문자 조합 조건은 두지 않는다. 길이의 위쪽 한도는 해시 방식(bcrypt)이
 * 앞 72바이트까지만 쓰기 때문에 둔다. 한도를 넘는 부분이 조용히 버려지면
 * 서로 다른 비밀번호가 같은 것으로 처리된다.
 */
public final class PasswordPolicy {

    /** 최소 글자 수. 가입 화면과 같은 방식(UTF-16 단위)으로 센다. */
    public static final int MIN_LENGTH = 8;

    /** UTF-8로 바꿨을 때의 최대 바이트 수 */
    public static final int MAX_BYTES = 72;

    /** 인스턴스를 만들지 않는 규칙 클래스다. */
    private PasswordPolicy() {
    }

    /**
     * 비밀번호가 규칙에 맞는지 검사한다.
     *
     * @param rawPassword 사용자가 입력한 비밀번호 원문
     * @throws InvalidValueException 8자보다 짧거나 72바이트보다 길 때
     */
    public static void check(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < MIN_LENGTH) {
            throw new InvalidValueException("SIZE", "비밀번호는 8자 이상이어야 합니다.");
        }
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new InvalidValueException("SIZE", "비밀번호가 너무 깁니다. 영문과 숫자 기준 72자까지 쓸 수 있습니다.");
        }
    }
}
