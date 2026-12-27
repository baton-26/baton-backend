package baton.batonback.notification.web;

import baton.batonback.notification.application.command.EmailTransactions;
import baton.batonback.notification.application.query.FailedEmails;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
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

/** 운영자만 최종 실패한 알림 이메일을 확인하고 재발송을 요청한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/email-deliveries")
class FailedEmailController {

    private final FailedEmails failures;
    private final EmailTransactions transactions;

    /** 조회한 실패의 누적 시도 횟수를 재요청의 버전으로 사용한다. */
    record Retry(@NotNull @Positive Integer attemptCount) {}

    /** 자동 재시도를 기다리는 건과 회원의 미읽음 알림은 포함하지 않는다. */
    @GetMapping("/failures")
    Slice<FailedEmails.Item> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return failures.list(user, cursor, size);
    }

    /** 202는 예약 접수 결과다. 실제 전송은 기존 발송 작업이 맡는다. */
    @PostMapping("/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void retry(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Retry body) {
        transactions.requestRetry(user, id, body.attemptCount());
    }
}
