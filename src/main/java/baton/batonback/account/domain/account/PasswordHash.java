package baton.batonback.account.domain.account;

import java.util.Objects;

/**
 * 비밀번호 해시다. 원문 비밀번호와 섞어 쓰지 않도록 타입을 나눈다.
 *
 * @param value 해시 방식 표시가 붙은 해시 문자열. 예: {@code {bcrypt}$2a$10$...}
 */
public record PasswordHash(String value) {

    /**
     * 해시 값이 비어 있지 않은지 확인한다.
     *
     * @param value 해시 문자열
     */
    public PasswordHash {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("비밀번호 해시가 비어 있다");
        }
    }

    /**
     * 로그에 해시가 그대로 찍히지 않도록 값을 가린다.
     *
     * @return 해시를 담지 않은 문자열
     */
    @Override
    public String toString() {
        return "PasswordHash[가림]";
    }
}
