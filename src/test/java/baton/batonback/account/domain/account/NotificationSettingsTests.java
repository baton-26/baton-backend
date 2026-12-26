package baton.batonback.account.domain.account;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 이메일 전송 여부를 판단하는 규칙과 변경 버전 확인을 DB 없이 검증한다. */
class NotificationSettingsTests {

    /** 전체 수신을 끈 동안에도 항목별 선택은 그대로 유지한다. */
    @Test
    void keepsBothTopicsWhileEmailIsOff() {
        var disabled = new NotificationSettings(0, false, true, true);
        assertThat(disabled.recommendations()).isTrue();
        assertThat(disabled.interviews()).isTrue();
        assertThat(disabled.receivesRecommendations()).isFalse();
        assertThat(disabled.receivesInterviewChanges()).isFalse();
        var interviews = new NotificationSettings(0, true, false, true);
        assertThat(interviews.receivesRecommendations()).isFalse();
        assertThat(interviews.receivesInterviewChanges()).isTrue();
    }

    /** 같은 입력은 갱신을 생략하며 다른 회원 변경이 있었다면 다시 조회해야 한다. */
    @Test
    void checksVersionEvenWhenSelectionsLookTheSame() {
        var current = new NotificationSettings(2, true, true, false);
        assertThat(current.requiresUpdate(new NotificationSettings(2, true, true, false))).isFalse();
        assertThat(current.requiresUpdate(new NotificationSettings(2, false, true, false))).isTrue();
        assertThatThrownBy(() -> current.requiresUpdate(new NotificationSettings(1, true, true, false)))
                .isInstanceOfSatisfying(BusinessException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
    }
}
