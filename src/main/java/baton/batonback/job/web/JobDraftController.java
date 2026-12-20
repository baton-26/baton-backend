package baton.batonback.job.web;

import baton.batonback.job.application.command.JobDraftService;
import baton.batonback.job.application.query.JobDraftViews.Detail;
import baton.batonback.job.application.query.JobDraftViews.Summary;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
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

/** 원장 본인이 작성 중인 공고를 관리한다. 공개 게시판에는 쓰지 않는다. */
@RestController
@RequestMapping("/api/v1/job-requests")
@RequiredArgsConstructor
class JobDraftController {

    private final JobDraftService service;

    /** 원장의 학원 한 곳에 새 초안을 만든다. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Detail create(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Create input) {
        var details = input.details() == null ? JobDetails.empty() : input.details().toDetails();
        return service.create(user, input.academyId(), details);
    }

    /** 본인의 초안 목록을 한 페이지씩 제공한다. */
    @GetMapping
    Slice<Summary> list(@AuthenticationPrincipal CurrentUser user, @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "10") int size) {
        return service.list(user, cursor, size);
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

    /** 학원만 고르고 작성 내용을 비워 둘 수 있는 최초 저장 요청이다. */
    record Create(@NotNull UUID academyId, JobDraftForm details) {}

    /** 수정은 빈 양식과 요청 누락을 구별하기 위해 details를 반드시 받는다. */
    record Edit(@NotNull @PositiveOrZero BigDecimal rowVersion, @NotNull JobDraftForm details) {}

    /** 삭제 전 마지막으로 확인한 행 버전이다. */
    record Version(@NotNull @PositiveOrZero BigDecimal rowVersion) {}
}
