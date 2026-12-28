package baton.batonback.matching.web;

import baton.batonback.matching.application.query.OperatorMatchQuery;
import baton.batonback.matching.application.query.OperatorMatchViews.Stage;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 운영자용 익명 매칭 검색과 상세 조회다. */
@RestController
@RequestMapping("/api/v1/admin/matches")
@RequiredArgsConstructor
class OperatorMatchController {

    private final OperatorMatchQuery query;

    /** 지연과 면접 종료 시각 경과 여부를 독립적으로 검색한다. */
    @GetMapping
    Slice<OperatorMatchQuery.Summary> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID jobRequestId, @RequestParam(required = false) Integer publicNo,
            @RequestParam(required = false) Integer matchNo, @RequestParam(required = false) Stage stage,
            @RequestParam(required = false) Boolean delayed, @RequestParam(required = false) Boolean past,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return query.list(user, new OperatorMatchQuery.Search(jobRequestId, publicNo, matchNo, stage, delayed, past,
                cursor), size);
    }

    /** 매칭 UUID를 사용하고 대리 기록은 기존 면접 API로만 처리한다. */
    @GetMapping("/{id}")
    OperatorMatchQuery.Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return query.detail(user, id);
    }
}
