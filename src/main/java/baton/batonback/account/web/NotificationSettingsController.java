package baton.batonback.account.web;

import baton.batonback.account.application.command.NotificationSettingsService;
import baton.batonback.account.domain.account.NotificationSettings;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** 본인의 선택형 이메일 수신 설정만 조회·교체한다. */
@RestController
@RequestMapping("/api/v1/accounts/me/notification-settings")
@RequiredArgsConstructor
class NotificationSettingsController {

    private final NotificationSettingsService settings;

    /** 문자열이나 숫자가 참·거짓으로 자동 변환되지 않도록 JSON 타입을 먼저 확인한다. */
    record Input(@NotNull JsonNode rowVersion, @NotNull JsonNode email,
                 @NotNull JsonNode recommendations, @NotNull JsonNode interviews) {

        /** 회원 ID와 필수 안내 해제 등 정의되지 않은 항목은 받지 않는다. */
        @JsonAnySetter
        public void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("지원하지 않는 알림 설정입니다.");
        }

        /** 버전은 음수가 아닌 정수, 세 설정은 실제 불리언만 허용한다. */
        NotificationSettings values() {
            if (!rowVersion.isIntegralNumber() || !rowVersion.canConvertToLong() || rowVersion.asLong() < 0
                    || !email.isBoolean() || !recommendations.isBoolean() || !interviews.isBoolean()) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
            return new NotificationSettings(rowVersion.asLong(), email.asBoolean(),
                    recommendations.asBoolean(), interviews.asBoolean());
        }
    }

    /** 필수 안내를 제외한 현재 선택과 다음 변경에 사용할 회원 버전을 반환한다. */
    @GetMapping
    NotificationSettings get(@AuthenticationPrincipal CurrentUser user) {
        return settings.get(user);
    }

    /** 잘못된 설정은 400, 이미 변경된 회원 버전은 409로 응답한다. */
    @PutMapping
    NotificationSettings change(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Input input) {
        return settings.change(user, input.values());
    }
}
