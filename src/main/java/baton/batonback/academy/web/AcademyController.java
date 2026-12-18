package baton.batonback.academy.web;

import baton.batonback.academy.application.command.AcademyService;
import baton.batonback.academy.application.query.AcademyLists;
import baton.batonback.academy.domain.Academy;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 원장이 자신의 학원을 등록하고 검수 결과를 확인하는 API다. */
@RestController
@RequestMapping("/api/v1/academies")
@RequiredArgsConstructor
class AcademyController {

    private final AcademyService service;

    /** 학원 선택 목록을 반환한다. */
    @GetMapping
    Slice<AcademyLists.Summary> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return service.owned(user, cursor, size);
    }

    /** 원장의 비공개 관리 화면용 상세 정보를 제공한다. */
    @GetMapping("/{id}")
    View detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return view(service.get(user, id));
    }

    /** 학원 하나를 새로 저장한다. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    View create(@AuthenticationPrincipal CurrentUser user, @RequestBody AcademyDetails input) {
        return view(service.create(user, input));
    }

    /** 학원 신청서의 현재 값을 교체한다. */
    @PutMapping("/{id}")
    View edit(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Edit input) {
        return view(service.edit(user, id, input.rowVersion(), input.details(),
                Boolean.TRUE.equals(input.confirmReverification())));
    }

    /** 제출 전 초안만 제거한다. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Version seen) {
        service.delete(user, id, seen.rowVersion());
    }

    /** 신청 또는 보완 후 재신청을 접수한다. */
    @PostMapping("/{id}/verifications")
    AcademyService.Receipt submit(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Submit input) {
        return service.submit(user, id, input.rowVersion(), input.verificationVersion());
    }

    /** 신청 회차와 원장에게 전달할 결과만 공개한다. */
    @GetMapping("/{id}/verifications")
    Slice<AcademyLists.Outcome> history(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return service.history(user, id, cursor, size);
    }

    /** 원장이 이전 회차와 현재 입력을 비교할 수 있다. */
    @GetMapping("/{id}/verifications/{reviewId}")
    AcademyDetails submitted(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @PathVariable UUID reviewId) {
        return service.submitted(user, id, reviewId);
    }

    /** 다른 회원의 식별자와 내부 상태는 응답 대상에서 뺀다. */
    private View view(Academy academy) {
        return new View(academy.id(), academy.details(), academy.status().name(), academy.verificationVersion(),
                academy.infoVersion(), academy.rowVersion());
    }

    /** 학원 소유자만 받는 신청서다. */
    record View(UUID id, AcademyDetails details, String verificationStatus, int verificationVersion,
            int infoVersion, long rowVersion) {}

    /** 확인한 버전과 변경할 값이다. */
    record Edit(@NotNull @PositiveOrZero Long rowVersion, @NotNull AcademyDetails details,
            Boolean confirmReverification) {}

    /** 초안 삭제 요청에도 버전이 필요하다. */
    record Version(@NotNull @PositiveOrZero Long rowVersion) {}

    /** 화면에서 확인한 신청 정보 버전과 행 버전이다. */
    record Submit(@NotNull @PositiveOrZero Long rowVersion, @NotNull @Positive Integer verificationVersion) {}
}
