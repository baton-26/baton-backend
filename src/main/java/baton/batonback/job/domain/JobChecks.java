package baton.batonback.job.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.FieldViolation;
import java.text.Normalizer;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** 입력값 원문을 오류나 로그에 넣지 않고 잘못된 입력란을 알려 준다. */
public final class JobChecks {

    private static final Pattern IDENTIFIER = Pattern.compile(
            "[0-9](?:[().+/-]*[0-9]){7}|@|https?://|www[.]|open[.]kakao[.]com"
                    + "|(?:카톡|카카오톡)(?:아이디|id)|[가-힣a-z0-9]{2,}(?:학원|교습소)",
            Pattern.CASE_INSENSITIVE);

    /** 상태 없는 입력 검사만 제공한다. */
    private JobChecks() {}

    /** 조건 위반 시 공통 오류 응답에 사용할 입력 경로를 남긴다. */
    static void require(boolean valid, String field) {
        if (!valid) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID,
                    List.of(new FieldViolation(field, "INVALID", "입력값을 확인해 주세요.")));
        }
    }

    /** 빈 입력을 미입력으로 통일한다. */
    static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** 전각 문자, 띄어쓰기, 보이지 않는 구분자를 정리한 뒤 연락처와 학원명을 검사한다. */
    public static void anonymous(String field, String value, int limit, Predicate<String> containsName) {
        if (value == null) {
            return;
        }
        require(value.length() <= limit && value.indexOf('\0') < 0, field);
        String compact = Normalizer.normalize(value, Normalizer.Form.NFKC)
                .replaceAll("[\\p{Z}\\p{Cf}\\s]", "");
        if (IDENTIFIER.matcher(compact).find() || containsName.test(compact)) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID, List.of(
                    new FieldViolation(field, "IDENTIFYING_TEXT", "연락처나 학원명은 입력할 수 없습니다.")));
        }
    }
}
