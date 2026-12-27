package baton.batonback.account.application.command;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/** 임의의 기기 토큰을 만들고 고정 길이의 대조 값만 저장소에 전달한다. */
public final class TokenSecrets {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 정적 메서드만 사용한다. */
    private TokenSecrets() {}

    /** 기기 번호는 조회에만 쓰고 인증에는 256비트 난수까지 대조한다. */
    static String refresh(UUID sid) {
        return sid + "." + random();
    }

    /** 브라우저 연결과 일회용 인증마다 독립된 256비트 값을 발급한다. */
    static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 메일 주소와 토큰 원문이 Redis에 남지 않게 한다. */
    public static String digest(String value) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", failure);
        }
    }
}
