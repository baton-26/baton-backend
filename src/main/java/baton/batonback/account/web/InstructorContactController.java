package baton.batonback.account.web;

import baton.batonback.account.application.command.InstructorContactService;
import baton.batonback.account.domain.account.InstructorContact;
import baton.batonback.platform.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 본인의 정보만 조회·저장한다. 공개 동의는 면접에서 따로 받는다. */
@RestController
@RequestMapping("/api/v1/accounts/me/contact")
@RequiredArgsConstructor
class InstructorContactController {

    private final InstructorContactService service;

    /** 이름과 연락처는 한 번에 교체한다. 계정 ID는 로그인 정보에서 가져온다. */
    record Contact(@NotNull @Positive Integer infoVersion, @NotBlank String name, @NotBlank String phone) {

        /** 요청을 출력할 때 입력값을 가린다. */
        @Override
        public String toString() {
            return "Contact[가림]";
        }
    }

    /** 현재 등록한 값과 저장에 필요한 버전을 돌려준다. */
    @GetMapping
    ResponseEntity<InstructorContact> get(@AuthenticationPrincipal CurrentUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(user));
    }

    /** 저장한 값이 브라우저나 프록시 캐시에 남지 않게 한다. */
    @PatchMapping
    ResponseEntity<InstructorContact> change(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Contact body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.change(user, body.infoVersion(), body.name(), body.phone()));
    }
}
