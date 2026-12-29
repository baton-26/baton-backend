package baton.batonback.matching.web;

import baton.batonback.matching.application.query.OperatorCandidateQuery;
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

/** 공고별 운영자 후보 조회다. 공개 전 강사의 회원 ID는 요청과 응답에 쓰지 않는다. */
@RestController
@RequestMapping("/api/v1/admin/job-requests/{id}/candidates")
@RequiredArgsConstructor
class OperatorCandidateController {

    private final OperatorCandidateQuery query;

    /** 공고와 교습 대상이 겹치는 후보의 비교 결과를 페이지로 조회한다. */
    @GetMapping
    Slice<OperatorCandidateQuery.Summary> list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return query.list(user, id, cursor, size);
    }

    /** 선택한 한 사람과 공고의 현재 조건만 비교한다. */
    @GetMapping("/{candidateId}")
    OperatorCandidateQuery.Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @PathVariable UUID candidateId) {
        return query.detail(user, id, candidateId);
    }
}
