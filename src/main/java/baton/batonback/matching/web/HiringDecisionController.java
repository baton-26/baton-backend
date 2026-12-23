package baton.batonback.matching.web;

import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.application.query.HiringQuery;
import baton.batonback.matching.application.query.HiringResult;
import baton.batonback.matching.application.query.HiringViews.Dispute;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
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

/** 강사의 응답과 운영자의 미처리 이의 확인·최종 결정을 분리한다. */
@RestController
@RequiredArgsConstructor
class HiringDecisionController {

    private final HiringDecisions decisions;
    private final HiringQuery query;

    /** 강사 본인이 채용 보고를 확인하거나 이의를 접수한다. */
    record Response(@NotNull Hiring.Answer answer) {}

    /** 양측을 직접 확인하고 결론과 내부 근거를 함께 제출한다. */
    record Review(@NotNull @AssertTrue Boolean bothChecked, @NotNull Hiring.Outcome outcome,
            @NotBlank @Size(max = 1000) String grounds) {

        /** 운영 메모가 요청 로그에 노출되지 않게 한다. */
        @Override
        public String toString() {
            return "Review[" + outcome + "]";
        }
    }

    /** 채용으로 보고된 해당 강사의 매칭만 처리한다. */
    @PostMapping("/api/v1/interviews/{id}/hiring-response")
    HiringResult respond(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Response body) {
        return decisions.respond(user, id, body.answer());
    }

    /** 조회만으로 사건을 처리 중으로 바꾸지 않는다. */
    @GetMapping("/api/v1/admin/hiring-disputes")
    Slice<Dispute> pending(@AuthenticationPrincipal CurrentUser user, @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "10") int size) {
        return query.disputes(user, cursor, size);
    }

    /** 근거와 담당자는 내부에 남기고 결과만 돌려준다. */
    @PostMapping("/api/v1/admin/hiring-disputes/{id}/resolve")
    HiringResult resolve(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Review body) {
        user.require("OPERATOR");
        return decisions.resolve(user, id, new Hiring.Resolution(body.outcome(), body.grounds()));
    }
}
