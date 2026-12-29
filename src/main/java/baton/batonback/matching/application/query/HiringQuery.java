package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 회원 본인의 면접 결과만 반환한다. 열람 동의가 끝나도 결과는 유지한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HiringQuery {

    private final HiringViews views;
    private final Clock clock;

    /** 종료된 건을 포함하여 결과를 다시 찾을 수 있다. */
    public Slice<HiringResult> list(CurrentUser user, UUID cursor, int size) {
        var viewer = Viewer.from(user);
        var rows = views.results(viewer, null, cursor, Slice.limit(size));
        var now = clock.instant();
        var results = rows.stream().map(row -> row.result(viewer, now)).toList();
        return Slice.from(results, size, result -> result.summary().id());
    }

    /** 진행 기록이 없는 면접과 다른 회원의 매칭은 구분하지 않는다. */
    public HiringResult detail(CurrentUser user, UUID id) {
        var viewer = Viewer.from(user);
        return views.results(viewer, id, null, 1).stream().findFirst()
                .map(row -> row.result(viewer, clock.instant()))
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
    }

    /** 권한을 확인한 뒤에만 읽기 전용 미처리 목록을 제공한다. */
    public Slice<HiringViews.Dispute> disputes(CurrentUser user, UUID cursor, int size) {
        user.require("OPERATOR");
        return Slice.from(views.pending(cursor, Slice.limit(size)), size, HiringViews.Dispute::id);
    }
}
