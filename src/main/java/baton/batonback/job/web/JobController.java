package baton.batonback.job.web;

import baton.batonback.job.application.command.JobService;
import baton.batonback.job.application.query.JobViews.Detail;
import baton.batonback.job.application.query.JobViews.Summary;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 본인 학원의 구인 초안과 모집 상태를 관리하는 원장 전용 API다. */
@RestController
@RequestMapping("/api/v1/job-requests")
@RequiredArgsConstructor
class JobController {

    private final JobService service;

    /** 원장의 학원 한 곳에 새 초안을 만든다. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Detail create(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Create input) {
        var details = input.details() == null ? JobDetails.empty() : input.details().toDetails();
        return service.create(user, input.academyId(), details);
    }

    /** 상태를 지정하지 않으면 모든 상태의 공고를 한 페이지씩 제공한다. */
    @GetMapping
    Slice<Summary> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) JobStatus status, @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "10") int size) {
        return service.list(user, status, cursor, size);
    }

    /** 이전에 저장한 조건과 아직 작성하지 않은 입력란을 조회한다. */
    @GetMapping("/{id}")
    Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return service.detail(user, id);
    }

    /** 초안 양식 전체를 교체한다. */
    @PutMapping("/{id}")
    Detail replace(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Edit input) {
        return service.replace(user, id, JobDraftForm.version(input.rowVersion()), input.details().toDetails());
    }

    /** 원장이 확인한 버전의 초안과 하위 조건을 함께 삭제한다. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Version input) {
        service.delete(user, id, JobDraftForm.version(input.rowVersion()));
    }

    /** 학원 인증과 필수 조건이 갖춰진 초안으로 모집을 시작한다. */
    @PostMapping("/{id}/open")
    Detail open(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Version input) {
        return service.change(user, id, JobDraftForm.version(input.rowVersion()), JobEvent.Type.OPENED);
    }

    /** 해당 공고의 새 모집을 일시 중지한다. */
    @PostMapping("/{id}/pause")
    Detail pause(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Version input) {
        return service.change(user, id, JobDraftForm.version(input.rowVersion()), JobEvent.Type.PAUSED);
    }

    /** 마감과 학원 승인 상태를 다시 확인하고 중지한 모집을 재개한다. */
    @PostMapping("/{id}/resume")
    Detail resume(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Version input) {
        return service.change(user, id, JobDraftForm.version(input.rowVersion()), JobEvent.Type.RESUMED);
    }

    /** 다시 모집할 수 없는 종료 상태로 바꾼다. */
    @PostMapping("/{id}/close")
    Detail close(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Version input) {
        return service.change(user, id, JobDraftForm.version(input.rowVersion()), JobEvent.Type.CLOSED);
    }

    /** 모집 진행과 별도로 게시판 공개 의사를 변경한다. */
    @PatchMapping("/{id}/visibility")
    Detail visibility(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Visibility input) {
        var event = input.boardVisible() ? JobEvent.Type.BOARD_ON : JobEvent.Type.BOARD_OFF;
        return service.change(user, id, JobDraftForm.version(input.rowVersion()), event);
    }

    /** 원장이 확인한 버전의 모집 중·중지 공고에서 마감 시각만 연장한다. */
    @PatchMapping("/{id}/deadline")
    Detail extendDeadline(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Deadline input) {
        return service.extendDeadline(user, id, JobDraftForm.version(input.rowVersion()), input.closesAt());
    }

    /** 학원만 고르고 작성 내용을 비워 둘 수 있는 최초 저장 요청이다. */
    record Create(@NotNull UUID academyId, JobDraftForm details) {}

    /** 수정은 빈 양식과 요청 누락을 구별하기 위해 details를 반드시 받는다. */
    record Edit(@NotNull @PositiveOrZero BigDecimal rowVersion, @NotNull JobDraftForm details) {}

    /** 상태 변경 또는 삭제 전 마지막으로 확인한 행 버전이다. */
    record Version(@NotNull @PositiveOrZero BigDecimal rowVersion) {}

    /** 설정 누락과 명시적인 비공개 요청을 구분한다. */
    record Visibility(@NotNull @PositiveOrZero BigDecimal rowVersion, @NotNull Boolean boardVisible) {}

    /** 마감 시각을 비우거나 조건 전체를 덮어쓰지 않는 연장 요청이다. */
    record Deadline(@NotNull @PositiveOrZero BigDecimal rowVersion, @NotNull Instant closesAt) {}

    /** 모집을 시작한 본인 공고의 조건 변경 결과를 저장 전에 확인한다. */
    @PostMapping("/{id}/conditions/preview")
    JobService.Preview preview(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Edit input) {
        return service.preview(user, id, JobDraftForm.version(input.rowVersion()), input.details().toDetails());
    }

    /** 공고 본문과 전후 조건, 확인한 영향을 함께 저장한다. */
    @PutMapping("/{id}/conditions")
    Detail revise(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Revision input) {
        return service.revise(user, id, JobDraftForm.version(input.rowVersion()), input.details().toDetails(),
                input.confirmation());
    }

    /** 미리보기와 동일한 양식에 사용자가 확인한 결과를 함께 보낸다. */
    record Revision(@NotNull @PositiveOrZero BigDecimal rowVersion, @NotNull JobDraftForm details,
            String confirmation) {}
}
