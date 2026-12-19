package baton.batonback.platform;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;

/** 서버가 검증한 회원 번호와 현재 역할만 업무 모듈에 전달한다. */
public record CurrentUser(UUID id, String role) {

    /** 요청 본문의 역할과 무관하게 인증된 역할을 검사한다. */
    public UUID require(String expected) {
        if (!role.equals(expected)) {
            throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        }
        return id;
    }
}
