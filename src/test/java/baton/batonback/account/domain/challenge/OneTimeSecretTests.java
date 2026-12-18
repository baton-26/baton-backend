package baton.batonback.account.domain.challenge;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 인증 링크에 넣는 일회성 토큰의 생성과 해시를 DB 없이 검사한다.
 */
class OneTimeSecretTests {

    /** 토큰은 주소에 그대로 넣을 수 있는 글자 43개다(무작위 32바이트). */
    @Test
    void generatesUrlSafeTokenOf43Characters() {
        assertThat(OneTimeSecret.generate().value()).matches("[A-Za-z0-9_-]{43}");
    }

    /** 만들 때마다 다른 값이 나온다. */
    @Test
    void generatesDifferentTokenEachTime() {
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            tokens.add(OneTimeSecret.generate().value());
        }

        assertThat(tokens).hasSize(1000);
    }

    /** 저장할 해시는 토큰 원문의 SHA-256(32바이트)이다. 같은 토큰은 항상 같은 해시가 된다. */
    @Test
    void digestIsSha256OfToken() throws Exception {
        OneTimeSecret secret = OneTimeSecret.generate();
        byte[] expected = MessageDigest.getInstance("SHA-256")
                .digest(secret.value().getBytes(StandardCharsets.UTF_8));

        assertThat(secret.digest()).hasSize(32).isEqualTo(expected);
        assertThat(secret.digest()).isEqualTo(secret.digest());
    }

    /** 로그에 토큰이 찍히지 않도록 문자열로 바꾸면 값을 가린다. 토큰을 담은 이벤트도 마찬가지다. */
    @Test
    void hidesValueInToString() {
        OneTimeSecret secret = OneTimeSecret.generate();
        EmailVerificationIssued event = new EmailVerificationIssued(UUID.randomUUID(), secret);

        assertThat(secret.toString()).doesNotContain(secret.value());
        assertThat(event.toString()).doesNotContain(secret.value());
    }
}
