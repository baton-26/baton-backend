package baton.batonback.matching.web;

import baton.batonback.matching.application.command.DisclosureService;
import baton.batonback.matching.application.command.DisclosureService.Review;
import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.matching.application.query.DisclosureStatus;
import baton.batonback.matching.domain.matchcase.Disclosure.Preview;
import baton.batonback.matching.domain.matchcase.Disclosure.Status;
import baton.batonback.platform.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 본인 미리보기·동의와 상대 원문 열람을 구분한다. */
@RestController
@RequestMapping("/api/v1/interviews/{id}")
@RequiredArgsConstructor
class DisclosureController {

    private final DisclosureService service;
    private final PrivateInformation information;

    /** 정보 원문을 보내지 않고 본인이 확인한 버전과 항목만 제출한다. */
    record Reviewed(@NotNull @Positive Integer scheduleVersion, @NotNull UUID slotId,
            @NotEmpty List<@NotBlank String> fields, @NotBlank String noticeVersion,
            @NotNull @Positive Integer accountInfoVersion, @Positive Integer academyInfoVersion,
            @PositiveOrZero Long venueVersion, @NotNull @PositiveOrZero Long revision) {

        /** 빠진 버전을 기본값으로 대체하지 않는다. */
        Preview value() {
            return new Preview(scheduleVersion, slotId, fields, noticeVersion, accountInfoVersion,
                    academyInfoVersion, venueVersion, revision);
        }

        /** 사용자가 임의로 보낸 항목은 출력하지 않는다. */
        @Override
        public String toString() {
            return "Reviewed[가림]";
        }
    }

    /** 동의하지 않았거나 확인하지 않은 양식은 받지 않는다. */
    record Agreement(@NotNull @AssertTrue Boolean agree, @NotNull @Valid Reviewed preview) {}

    /** 학원 주소가 기본값인 경우에도 화면에서 본 학원 정보 버전을 대조한다. */
    record Venue(@NotNull @Positive Integer scheduleVersion, @NotNull UUID slotId,
            @NotNull @PositiveOrZero Long venueVersion, @NotNull @Positive Integer academyInfoVersion,
            @NotNull @Size(max = 300) String venue) {

        /** 주소를 출력하지 않는다. */
        @Override
        public String toString() {
            return "Venue[가림]";
        }
    }

    /** 확정한 면접 한 건의 본인 값과 확인 정보를 조회한다. */
    @GetMapping("/disclosure")
    ResponseEntity<Review> preview(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.preview(user, id));
    }

    /** 원문 없이 면접·채용 결과의 현재 열람 가능 여부와 비교 값을 확인한다. */
    @GetMapping("/disclosure/status")
    ResponseEntity<DisclosureStatus> status(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.status(user, id));
    }

    /** 동의 저장 후에도 내 동의 여부와 공개 가능 여부만 반환한다. */
    @PostMapping("/disclosure/consent")
    Status consent(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Agreement body) {
        return service.consent(user, id, body.preview().value());
    }

    /** 원장은 새 장소를 본인 화면에서 확인한다. */
    @PatchMapping("/venue")
    ResponseEntity<Review> relocate(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Venue body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.relocate(user, id,
                body.scheduleVersion(), body.slotId(), body.venueVersion(), body.academyInfoVersion(), body.venue()));
    }

    /** 양측 동의와 자격을 확인한 이 요청에서만 상대 정보를 표시한다. */
    @GetMapping("/disclosure/counterpart")
    ResponseEntity<PrivateInformation.Information> counterpart(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(information.read(user, id));
    }
}
