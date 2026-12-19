package baton.batonback.academy.web;

import baton.batonback.academy.application.command.AcademyReviewService;
import baton.batonback.academy.application.query.AcademyLists;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.Verification;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 운영자 전용 학원 심사 경로다. 실제 권한은 서비스에서 재확인한다. */
@RestController
@RequestMapping("/api/v1/admin/academy-verifications")
@RequiredArgsConstructor
class ReviewController {

    private final AcademyReviewService service;

    /** 상태별 대기열을 신청 순서로 읽는다. */
    @GetMapping
    Slice<AcademyLists.Ticket> queue(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(defaultValue = "PENDING") ReviewStatus status,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return service.queue(user, status, cursor, size);
    }

    /** 비공개 신청서 열람은 매번 감사 기록에 남긴다. */
    @GetMapping("/{id}")
    AcademyReviewService.Detail review(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return service.open(user, id);
    }

    /** 현재 검수 건에 연결된 학원의 회차 목록이다. */
    @GetMapping("/{id}/history")
    Slice<AcademyLists.Outcome> history(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return service.history(user, id, cursor, size);
    }

    /** 처리 결과를 저장한 뒤에는 본문을 반환하지 않는다. */
    @PostMapping("/{id}/decide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Input input) {
        service.decide(user, id, input.rowVersion(), input.academyVersion(), input.decision());
    }

    /** 두 화면이 동시에 승인하지 못하도록 학원과 회차의 버전을 함께 받는다. */
    record Input(@NotNull @PositiveOrZero Long rowVersion, @NotNull @PositiveOrZero Long academyVersion,
            @NotNull Verification.Decision decision) {}
}
