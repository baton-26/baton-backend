package baton.batonback.shared;

import java.text.Normalizer;
import java.util.Locale;

/** 학원 정보와 강사의 제외 목록이 같은 규칙으로 비교되도록 한다. */
public final class AcademyKeys {

    /** 조회나 저장 기능을 갖지 않는 값 변환 도구다. */
    private AcademyKeys() {}

    /** 공백과 기호 및 맨 끝의 학원·교습소만 제거한다. 유사도 검색은 하지 않는다. */
    public static String name(String value) {
        if (value == null) {
            return null;
        }
        return Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "").replaceFirst("(학원|교습소)$", "");
    }

    /** 국제 번호 자동 변환 없이 입력에서 숫자만 비교한다. */
    public static String phone(String value) {
        return value == null || value.isBlank() ? null : value.replaceAll("[^0-9]", "");
    }
}
