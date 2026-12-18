package baton.batonback.account.domain.account;

import baton.batonback.account.domain.InvalidValueException;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 이메일 주소다. 만들 때 형식을 검사하고 저장·비교에 쓰는 모양으로 맞춘다.
 *
 * <p>앞뒤 공백을 지우고 전체를 소문자로 바꾼다. 같은 사람이 대소문자만 다르게 써서
 * 두 번 가입하는 것을 막기 위해서다.
 *
 * @param value 공백을 지우고 소문자로 바꾼 주소
 */
public record EmailAddress(String value) {

    /** 주소의 최대 길이. 메일 표준이 정한 전체 길이 한도다. */
    private static final int MAX_LENGTH = 254;

    /** 공백 없이 {@code 이름@도메인.끝} 모양인지 본다. 가입 화면의 검사와 같은 기준이다. */
    private static final Pattern FORMAT = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    /**
     * 주소를 저장·비교용 모양으로 맞추고 형식을 검사한다.
     *
     * @param value 사용자가 입력한 주소
     * @throws InvalidValueException 비어 있거나, 형식이 다르거나, 너무 길 때
     */
    public EmailAddress {
        if (value == null) {
            throw invalidFormat();
        }
        value = value.strip().toLowerCase(Locale.ROOT);
        if (value.length() > MAX_LENGTH || !FORMAT.matcher(value).matches()) {
            throw invalidFormat();
        }
    }

    /**
     * 로그와 오류 문구에 주소가 그대로 찍히지 않도록 값을 가린다.
     *
     * @return 주소를 담지 않은 문자열
     */
    @Override
    public String toString() {
        return "EmailAddress[가림]";
    }

    /**
     * 형식 오류를 알리는 예외를 만든다. 문구에 입력한 주소를 넣지 않는다.
     *
     * @return 이메일 형식 오류
     */
    private static InvalidValueException invalidFormat() {
        return new InvalidValueException("EMAIL", "이메일 형식이 올바르지 않습니다.");
    }
}
