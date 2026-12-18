package baton.batonback.account.domain.account;

import baton.batonback.account.domain.InvalidValueException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 이메일 주소의 형식 검사와 저장·비교용 모양 맞추기를 DB 없이 검사한다.
 */
class EmailAddressTests {

    /** 앞뒤 공백을 지우고 전체를 소문자로 바꾼다. 대소문자만 다른 주소는 같은 주소로 본다. */
    @Test
    void stripsAndLowercases() {
        EmailAddress email = new EmailAddress("  Teacher.Kim@Example.COM \n");

        assertThat(email.value()).isEqualTo("teacher.kim@example.com");
        assertThat(email).isEqualTo(new EmailAddress("teacher.kim@example.com"));
    }

    /** 이름@도메인.끝 모양이 아니면 받지 않는다. 오류 문구에는 입력한 주소를 넣지 않는다. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "plain", "no-at.example.com", "a@b", "a@@b.com", "a b@c.com", "@b.com",
            "a@.com", "a@b."})
    void rejectsMalformedAddress(String raw) {
        assertThatThrownBy(() -> new EmailAddress(raw))
                .isInstanceOfSatisfying(InvalidValueException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("EMAIL");
                    assertThat(exception.getMessage()).isEqualTo("이메일 형식이 올바르지 않습니다.");
                });
    }

    /** 전체 길이 254자까지 받고 그보다 길면 받지 않는다. */
    @Test
    void limitsLengthTo254() {
        String domain = "@example.com";
        String longest = "a".repeat(254 - domain.length()) + domain;

        assertThat(new EmailAddress(longest).value()).hasSize(254);
        assertThatThrownBy(() -> new EmailAddress("a" + longest)).isInstanceOf(InvalidValueException.class);
    }

    /** 로그에 주소가 찍히지 않도록 문자열로 바꾸면 값을 가린다. */
    @Test
    void hidesValueInToString() {
        assertThat(new EmailAddress("teacher.kim@example.com").toString())
                .doesNotContain("teacher")
                .doesNotContain("example.com");
    }
}
