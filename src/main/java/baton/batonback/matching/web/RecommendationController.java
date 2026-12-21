package baton.batonback.matching.web;

import baton.batonback.matching.application.query.RecommendationQuery;
import baton.batonback.matching.application.query.RecommendationResult.Detail;
import baton.batonback.matching.application.query.RecommendationResult.Summary;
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

/** 로그인한 원장과 강사 본인의 응답 대기 추천만 제공한다. */
@RestController
@RequestMapping("/api/v1/recommendations")
@RequiredArgsConstructor
class RecommendationController {

    private final RecommendationQuery query;

    /** 일치도 순으로 추천을 보여 준다. 조회만으로 응답 상태를 변경하지 않는다. */
    @GetMapping
    Slice<Summary> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return query.list(user, cursor, size);
    }

    /** 요청한 매칭의 현재 회차에서 익명으로 공개할 수 있는 조건만 제공한다. */
    @GetMapping("/{id}")
    Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return query.detail(user, id);
    }
}
