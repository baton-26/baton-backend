package baton.batonback.account.domain.challenge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 인증 링크에 담아 보내는 일회성 비밀값(토큰)이다.
 *
 * <p>원문은 메일로만 나가고 서버에는 해시만 저장한다. DB가 유출돼도 링크를 만들 수 없게 하기 위해서다.
 * 원문이 로그에 찍히지 않도록 {@link #toString()}은 값을 가린다.
 */
public final class OneTimeSecret {

    /** 무작위 바이트 수. 256비트라 추측으로 맞힐 수 없다. */
    private static final int RANDOM_BYTES = 32;

    /** 32바이트를 채움 문자 없이 Base64 URL로 표현한 길이다. */
    private static final int TOKEN_LENGTH = 43;

    /** 예측할 수 없는 난수를 만드는 생성기다. 여러 스레드가 함께 써도 된다. */
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 주소에 그대로 넣을 수 있는 글자로 바꾼 토큰 원문 */
    private final String value;

    /**
     * @param value 토큰 원문
     */
    private OneTimeSecret(String value) {
        this.value = value;
    }

    /**
     * 새 토큰을 무작위로 만든다.
     *
     * @return 주소에 넣을 수 있는 글자 43개로 된 토큰
     */
    public static OneTimeSecret generate() {
        byte[] bytes = new byte[RANDOM_BYTES];
        RANDOM.nextBytes(bytes);
        return new OneTimeSecret(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
    }

    /** 제출한 링크의 값을 저장된 해시와 비교한다. 전달받은 원문은 보관하지 않는다. */
    static boolean matches(String submitted, byte[] expectedDigest) {
        if (submitted == null || submitted.length() != TOKEN_LENGTH) {
            return false;
        }
        return MessageDigest.isEqual(expectedDigest, new OneTimeSecret(submitted).digest());
    }

    /**
     * 토큰 원문을 반환한다. 메일 본문을 만들 때만 쓰고 저장하거나 로그에 남기지 않는다.
     *
     * @return 토큰 원문
     */
    public String value() {
        return value;
    }

    /**
     * 저장할 해시(SHA-256)를 계산한다.
     *
     * <p>토큰이 충분히 긴 난수라 대입 공격에 느린 해시가 필요하지 않다.
     *
     * @return 32바이트 해시
     */
    public byte[] digest() {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            // SHA-256은 모든 Java 실행 환경이 반드시 제공한다.
            throw new IllegalStateException("SHA-256을 쓸 수 없다", exception);
        }
    }

    /**
     * 로그에 토큰이 그대로 찍히지 않도록 값을 가린다.
     *
     * @return 토큰을 담지 않은 문자열
     */
    @Override
    public String toString() {
        return "OneTimeSecret[가림]";
    }
}
