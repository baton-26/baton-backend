package baton.batonback.matching.web;

import baton.batonback.matching.application.query.OperatorJobQuery;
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

/** 운영자가 익명 조건과 추천 현황을 조회하는 전용 경로다. */
@RestController
@RequestMapping("/api/v1/admin/job-requests")
@RequiredArgsConstructor
class OperatorJobController {

    private final OperatorJobQuery query;

    /** 표시 번호로 검색하고 마지막 공고 UUID로 다음 페이지를 읽는다. */
    @GetMapping
    Slice<OperatorJobQuery.Summary> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) OperatorJobQuery.Status status,
            @RequestParam(required = false) Integer publicNo, @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "10") int size) {
        return query.list(user, status, publicNo, cursor, size);
    }

    /** 모집 중인 공고의 현재 조건과 이력을 제공한다. */
    @GetMapping("/{id}")
    OperatorJobQuery.Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return query.detail(user, id);
    }
}
