package baton.batonback.safety.web;

import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.application.command.ReportReview;
import baton.batonback.safety.application.query.ReviewQuery;
import baton.batonback.safety.domain.Review;
import baton.batonback.safety.domain.Reviews;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

/** 회원용 신고 접수 경로와 분리한 운영자 검토 API다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/reports")
class ReportReviewController {

    private final ReportReview review;
    private final ReviewQuery query;

    /** 처음 확인한 신고의 버전이다. */
    record Start(@NotNull @PositiveOrZero Long version) {}

    /** 처리자와 대상 회원은 서버에서 결정한다. */
    record Resolve(@NotNull @PositiveOrZero Long version, @NotNull Review.Action action,
            @NotBlank String resolution, @NotBlank String reporterReply, String internalNote) {}

    /** 조기 해제 사유는 운영자 내부 기록이다. */
    record Release(@NotBlank String reason) {}

    /** 처리 상태별로 오래된 접수부터 확인한다. */
    @GetMapping
    Slice<Reviews.Summary> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(defaultValue = "NEW") Review.Status status, @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "10") int size) {
        return query.list(user, status, cursor, size);
    }

    /** 신고 당시 사본과 관련 처리 이력을 읽는다. */
    @GetMapping("/{id}")
    ReviewQuery.Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return query.detail(user, id);
    }

    /** 검토를 맡은 운영자를 기록한다. */
    @PostMapping("/{id}/review")
    ReportReview.Result start(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Start input) {
        return review.start(user, id, input.version());
    }

    /** 검토 중인 신고의 결정을 확정한다. */
    @PostMapping("/{id}/resolve")
    ReportReview.Result resolve(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Resolve input) {
        var decision = new Review.Decision(input.action(), input.resolution(), input.reporterReply(), input.internalNote());
        return review.resolve(user, id, input.version(), decision);
    }

    /** 이 신고의 정지만 조기 해제한다. */
    @PostMapping("/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Release input) {
        review.revoke(user, id, input.reason());
    }
}
