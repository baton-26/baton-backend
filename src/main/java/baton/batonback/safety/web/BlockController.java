package baton.batonback.safety.web;

import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.BlockMatches;
import baton.batonback.safety.application.command.AccountBlocks;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 상대의 계정 ID를 주고받지 않는 차단 API다. */
@RestController
@RequestMapping("/api/v1/blocks")
@RequiredArgsConstructor
class BlockController {

    private final AccountBlocks blocks;

    /** 매칭 상세에서 받은 매칭 ID만 사용한다. */
    record Request(@NotNull UUID caseId) {}

    /** 저장 직전 예상되는 추천 종료와 면접 취소 수다. */
    @GetMapping("/preview")
    BlockMatches.Impact preview(@AuthenticationPrincipal CurrentUser user, @RequestParam UUID caseId) {
        return blocks.preview(user, caseId);
    }

    /** 기존 차단이면 원래 차단 ID와 시작 시각을 돌려준다. */
    @PostMapping
    AccountBlocks.Item block(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Request request) {
        return blocks.block(user, request.caseId());
    }

    /** 최신 차단부터 조회한다. */
    @GetMapping
    Slice<AccountBlocks.Item> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return blocks.list(user, cursor, size);
    }

    /** 로그인한 회원의 차단만 해제한다. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unblock(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        blocks.unblock(user, id);
    }
}
