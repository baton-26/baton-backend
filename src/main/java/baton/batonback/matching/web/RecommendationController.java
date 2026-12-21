package baton.batonback.matching.web;

import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.application.query.RecommendationQuery;
import baton.batonback.matching.application.query.RecommendationResult.Detail;
import baton.batonback.matching.application.query.RecommendationResult.Summary;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 원장과 강사의 추천 조회와 면접 의사 제출을 처리한다. */
@RestController
@RequestMapping("/api/v1/recommendations")
@RequiredArgsConstructor
class RecommendationController {

    private final RecommendationQuery query;
    private final RecommendationResponses responses;

    /** 화면에 표시한 회차와 응답만 받는다. 회원과 역할은 로그인 정보에서 확인한다. */
    record Answer(@NotNull UUID roundId, @NotNull @Pattern(regexp = "WANT|DECLINE") String intent) {}

    /** 기한 도달로 인한 종료까지 저장된 뒤에 늦은 요청을 거절한다. */
    @PostMapping("/{id}/respond")
    RecommendationResponses.Result respond(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Answer answer) {
        return responses.respond(user, id, answer.roundId(), Intent.valueOf(answer.intent()))
                .orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));
    }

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
