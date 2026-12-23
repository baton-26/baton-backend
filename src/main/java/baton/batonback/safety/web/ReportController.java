package baton.batonback.safety.web;

import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.application.command.ReportIntake;
import baton.batonback.safety.application.query.ReviewQuery;
import baton.batonback.safety.domain.AbuseReport;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 매칭 화면에서의 신고 접수만 허용한다. */
@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
class ReportController {

    private final ReportIntake intake;
    private final ReviewQuery query;

    /** 신고자는 본인 접수 번호의 공개용 답변만 읽을 수 있다. */
    @GetMapping("/{reportNo}")
    ReviewQuery.Reply reply(@AuthenticationPrincipal CurrentUser user, @PathVariable String reportNo) {
        return query.reply(user, reportNo);
    }

    /** 매칭·회차·요청 번호와 신고자가 직접 적을 수 있는 항목만 받는다. */
    record Input(@NotNull UUID requestId, @NotNull UUID caseId, @NotNull UUID roundId,
            @NotNull AbuseReport.Category category, @NotNull AbuseReport.Type reportType,
            @NotBlank @Size(max = 2000) String reason) {

        /** 대상 계정, 사본이나 첨부 등 허용하지 않은 필드는 거부한다. */
        @JsonAnySetter
        public void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("지원하지 않는 신고 항목입니다.");
        }
    }

    /** 같은 요청 번호로 재전송할 수 있다. */
    @PostMapping
    ReportIntake.Receipt report(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Input input) {
        return intake.submit(user, new AbuseReport.Submission(input.requestId(), input.caseId(), input.roundId(),
                input.category(), input.reportType(), input.reason()));
    }
}
