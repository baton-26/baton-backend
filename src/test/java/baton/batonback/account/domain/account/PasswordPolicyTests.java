package baton.batonback.account.domain.account;

import baton.batonback.account.domain.InvalidValueException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 비밀번호 길이 규칙을 DB 없이 검사한다.
 */
class PasswordPolicyTests {

    /** 8자면 받는다. 문자 조합 조건은 없다. */
    @Test
    void acceptsEightCharacters() {
        assertThatCode(() -> PasswordPolicy.check("abcdefgh")).doesNotThrowAnyException();
        assertThatCode(() -> PasswordPolicy.check("12345678")).doesNotThrowAnyException();
    }

    /** 7자 이하와 빈 값은 받지 않는다. */
    @Test
    void rejectsShorterThanEight() {
        for (String tooShort : new String[] {null, "", "abcdefg"}) {
            assertThatThrownBy(() -> PasswordPolicy.check(tooShort))
                    .isInstanceOfSatisfying(InvalidValueException.class, exception -> {
                        assertThat(exception.code()).isEqualTo("SIZE");
                        assertThat(exception.getMessage()).isEqualTo("비밀번호는 8자 이상이어야 합니다.");
                    });
        }
    }

    /** 72바이트까지 받고 73바이트부터 받지 않는다. 넘는 부분이 조용히 버려지면 안 되기 때문이다. */
    @Test
    void limitsLengthTo72Bytes() {
        assertThatCode(() -> PasswordPolicy.check("a".repeat(72))).doesNotThrowAnyException();
        assertThatThrownBy(() -> PasswordPolicy.check("a".repeat(73)))
                .isInstanceOfSatisfying(InvalidValueException.class,
                        exception -> assertThat(exception.code()).isEqualTo("SIZE"));
    }

    /** 길이 한도는 글자 수가 아니라 바이트 수로 센다. 한글은 한 글자가 3바이트다. */
    @Test
    void countsUpperLimitInBytes() {
        String twentyFourKorean = "가".repeat(24);
        String twentyFiveKorean = "가".repeat(25);

        assertThat(twentyFourKorean.getBytes(StandardCharsets.UTF_8)).hasSize(72);
        assertThatCode(() -> PasswordPolicy.check(twentyFourKorean)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PasswordPolicy.check(twentyFiveKorean)).isInstanceOf(InvalidValueException.class);
    }

    /** 오류 문구에 입력한 비밀번호를 넣지 않는다. */
    @Test
    void doesNotEchoPasswordInMessage() {
        assertThatThrownBy(() -> PasswordPolicy.check("s3cret"))
                .hasMessageNotContaining("s3cret");
    }
}
