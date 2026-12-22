package baton.batonback.matching.web;

import baton.batonback.matching.application.command.HiringReports;
import baton.batonback.matching.application.query.HiringQuery;
import baton.batonback.matching.application.query.HiringResult;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 면접 진행 이후의 채용 보고와 당사자 결과 조회다. */
@RestController
@RequiredArgsConstructor
class HiringController {

    private final HiringReports reports;
    private final HiringQuery query;

    /** 원장이 채용을 보고하면 모집 종료 여부를 명시적으로 선택해야 한다. */
    record Request(@NotNull Hiring.Outcome outcome, Boolean closeJob, Long jobVersion, @Size(max = 500) String reason) {

        /** 누락된 선택을 임의로 모집 종료로 해석하지 않는다. */
        Hiring.Report value(boolean owner) {
            if (owner && outcome == Hiring.Outcome.HIRED && closeJob == null) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
            return new Hiring.Report(outcome, Boolean.TRUE.equals(closeJob), jobVersion, reason);
        }

        /** 내부 사유가 요청 로그에 남지 않게 한다. */
        @Override
        public String toString() {
            return "Request[" + outcome + "]";
        }
    }

    /** 해당 원장의 채용 보고다. */
    @PostMapping("/api/v1/interviews/{id}/hiring-result")
    HiringResult report(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Request body) {
        user.require("OWNER");
        return reports.report(user, id, body.value(true));
    }

    /** 대리 기록 시 운영자는 공고를 닫을 수 없다. */
    @PostMapping("/api/v1/admin/interviews/{id}/hiring-result")
    HiringResult reportForOwner(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Request body) {
        user.require("OPERATOR");
        return reports.report(user, id, body.value(false));
    }

    /** 원장과 강사가 자신의 면접 진행 후 결과를 찾는다. */
    @GetMapping("/api/v1/interviews/hiring-results")
    Slice<HiringResult> list(@AuthenticationPrincipal CurrentUser user, @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "10") int size) {
        return query.list(user, cursor, size);
    }

    /** 알림을 연 시점의 최신 결과와 응답 기한만 전달한다. */
    @GetMapping("/api/v1/interviews/{id}/hiring-result")
    HiringResult detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return query.detail(user, id);
    }
}
