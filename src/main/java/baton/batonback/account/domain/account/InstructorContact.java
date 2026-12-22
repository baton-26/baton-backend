package baton.batonback.account.domain.account;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.Objects;

/** 가입 직후 비어 있을 수 있는 본인 정보와 공개용 버전이다. */
public record InstructorContact(String name, String phone, int infoVersion) {

    /** 저장 전 본인이 본 버전을 대조한다. 표기만 바뀌면 기존 동의를 유지한다. */
    public InstructorContact change(int expected, String nextName, String nextPhone) {
        if (expected != infoVersion) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        if (nextName == null || nextName.length() > 80 || !nextName.strip().matches("[\\p{L}][\\p{L}\\p{M} .·'’-]*")
                || nextPhone == null || !nextPhone.matches("[0-9 -]{8,30}")) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        var normalized = nextPhone.replace("-", "").replace(" ", "");
        if (!normalized.matches("[0-9]{8,11}")) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        var cleanName = nextName.strip();
        if (Objects.equals(name, cleanName) && Objects.equals(phone, normalized)) return this;
        return new InstructorContact(cleanName, normalized, infoVersion + 1);
    }

    /** 회원 정보가 요청 처리 로그에 섞이지 않게 한다. */
    @Override
    public String toString() {
        return "InstructorContact[가림]";
    }
}
