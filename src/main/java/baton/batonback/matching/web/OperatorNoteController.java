package baton.batonback.matching.web;

import baton.batonback.matching.application.command.WriteOperatorNote;
import baton.batonback.matching.application.query.OperatorNoticeQuery;
import baton.batonback.matching.application.query.OperatorNoticeViews.Notice;
import baton.batonback.matching.domain.operation.OperatorNote;
import baton.batonback.matching.domain.operation.OperatorNote.Kind;
import baton.batonback.matching.domain.operation.OperatorNote.Receipt;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 회원에게 발송하는 경로와 내부에만 남기는 경로를 분리한다. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class OperatorNoteController {

    private final WriteOperatorNote writes;
    private final OperatorNoticeQuery query;

    /** 작성자, 수신자, 이력 종류와 공개 범위는 요청에서 받지 않는다. */
    record Input(UUID requestId, UUID jobRequestId, UUID caseId, String message) {

        /** 요청 경로가 지정한 범위에만 기록한다. */
        OperatorNote as(Kind kind) {
            return new OperatorNote(requestId, new Target(jobRequestId, caseId), kind, message);
        }

        /** 메모 원문이 로그에 노출되지 않게 한다. */
        @Override
        public String toString() {
            return "Input[operator note]";
        }
    }

    /** 공고 소유자 또는 매칭 양측에 서비스 내 안내를 보낸다. */
    @PostMapping("/admin/notices")
    @ResponseStatus(HttpStatus.CREATED)
    Receipt notice(@AuthenticationPrincipal CurrentUser user, @RequestBody Input input) {
        user.require("OPERATOR");
        return writes.write(user, input.as(Kind.OPERATOR_NOTICE));
    }

    /** 운영자 이력에만 메모를 남긴다. */
    @PostMapping("/admin/internal-memos")
    @ResponseStatus(HttpStatus.CREATED)
    Receipt memo(@AuthenticationPrincipal CurrentUser user, @RequestBody Input input) {
        user.require("OPERATOR");
        return writes.write(user, input.as(Kind.INTERNAL_MEMO));
    }

    /** 내 공고나 매칭에 대해 내가 수신한 안내만 조회한다. */
    @GetMapping("/operator-notices")
    Slice<Notice> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID jobRequestId, @RequestParam(required = false) UUID caseId,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return query.list(user, new Target(jobRequestId, caseId), cursor, size);
    }
}
