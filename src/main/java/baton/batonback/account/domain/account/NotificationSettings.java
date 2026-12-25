package baton.batonback.account.domain.account;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;

/** 이메일 전체 수신과 각 주제 선택은 별개로 보존한다. 계정·인증 안내는 선택 대상에 포함하지 않는다. */
public record NotificationSettings(long rowVersion, boolean email, boolean recommendations, boolean interviews) {

    /** 다른 기기에서 저장한 값은 덮어쓰지 않는다. 같은 버전의 같은 선택은 저장하지 않는다. */
    public boolean requiresUpdate(NotificationSettings requested) {
        if (rowVersion != requested.rowVersion) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return !equals(requested);
    }

    /** 이메일 전송 시점에 전체 설정과 추천 설정을 함께 적용한다. */
    public boolean receivesRecommendations() {
        return email && recommendations;
    }

    /** 전체 수신을 꺼도 면접 항목의 선택 자체는 유지한다. */
    public boolean receivesInterviewChanges() {
        return email && interviews;
    }
}
