package baton.batonback.matching.web;

import baton.batonback.matching.application.query.OperatorWorkQuery;
import baton.batonback.matching.application.query.WorkPage;
import baton.batonback.matching.application.query.WorkType;
import baton.batonback.platform.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 운영자에게 검수부터 발송 실패까지 처리할 업무를 한 목록으로 제공한다. */
@RestController
@RequiredArgsConstructor
class OperatorWorkController {

    private final OperatorWorkQuery query;

    /** 검색어와 유형·긴급 여부를 함께 적용하고 이동할 업무 식별자만 제공한다. */
    @GetMapping("/api/v1/admin/work-items")
    WorkPage list(@AuthenticationPrincipal CurrentUser user, @RequestParam(required = false) WorkType type,
            @RequestParam(required = false) Boolean urgent, @RequestParam(required = false) String q,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "10") int size) {
        return query.list(user, type, urgent, q, cursor, size);
    }
}
