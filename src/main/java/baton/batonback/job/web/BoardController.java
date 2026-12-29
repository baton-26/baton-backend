package baton.batonback.job.web;

import baton.batonback.job.application.query.BoardQuery;
import baton.batonback.job.application.query.BoardQuery.Entry;
import baton.batonback.job.application.query.BoardQuery.Search;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 원장 관리 API와 독립된 읽기 전용 익명 공고 게시판이다. */
@RestController
@RequestMapping("/api/v1/public-jobs")
@RequiredArgsConstructor
class BoardController {

    private final BoardQuery query;

    /** 로그인 정보가 없으면 공개 요약만 조회한다. */
    @GetMapping
    Slice<Entry> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) String districtId, @RequestParam(required = false) String subject,
            @RequestParam(required = false) String workRegionId, @RequestParam(required = false) String grade,
            @RequestParam(required = false) Integer weekday, @RequestParam(required = false) Integer cursor,
            @RequestParam(defaultValue = "10") int size) {
        return query.list(user, new Search(districtId, subject, workRegionId, grade, weekday), cursor, size);
    }

    /** 게시판에는 원장용 식별자 대신 변경되지 않는 공개 번호를 사용한다. */
    @GetMapping("/{publicNo}")
    Entry detail(@AuthenticationPrincipal CurrentUser user, @PathVariable int publicNo) {
        return query.detail(user, publicNo);
    }
}
