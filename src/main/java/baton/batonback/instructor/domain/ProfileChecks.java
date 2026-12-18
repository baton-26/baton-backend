package baton.batonback.instructor.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.FieldViolation;
import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** 비공개 추천 화면에 사용할 자유 입력과 조건별 오류를 검사한다. */
final class ProfileChecks {

    private static final Pattern IDENTIFYING = Pattern.compile(
            "[0-9](?:[().+/-]*[0-9]){7}|@|https?://|www[.]|open[.]kakao[.]com"
                    + "|(?:카톡|카카오톡)(?:아이디|id)|[가-힣a-z0-9]{2,}(?:학원|교습소)",
            Pattern.CASE_INSENSITIVE);

    /** 검증 도구는 상태를 갖지 않는다. */
    private ProfileChecks() {}

    /** 저장할 수 없는 입력은 원문을 넣지 않고 해당 항목만 알린다. */
    static void require(boolean valid, String field) {
        if (!valid) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID,
                    List.of(new FieldViolation(field, "INVALID", "입력값을 확인해 주세요.")));
        }
    }

    /** 공백이나 전각 문자로 분리한 연락처도 검사하되 원본은 기록하지 않는다. */
    static void anonymous(String field, String text, int limit) {
        if (text == null) {
            return;
        }
        require(text.length() <= limit, field);
        String compact = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replaceAll("[\\p{Z}\\p{Cf}\\s]", "");
        if (IDENTIFYING.matcher(compact).find()) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID, List.of(
                    new FieldViolation(field, "IDENTIFYING_TEXT", "연락처나 학원명은 입력할 수 없습니다.")));
        }
    }
}
