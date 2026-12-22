package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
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

    /** 종료된 건을 포함하여 결과를 다시 찾을 수 있다. */
    public Slice<HiringResult> list(CurrentUser user, UUID cursor, int size) {
        var rows = views.results(Viewer.from(user), null, cursor, Slice.limit(size));
        return Slice.from(rows.stream().map(HiringViews.Row::result).toList(), size, HiringResult::id);
    }

    /** 진행 기록이 없는 면접과 다른 회원의 매칭은 구분하지 않는다. */
    public HiringResult detail(CurrentUser user, UUID id) {
        return views.results(Viewer.from(user), id, null, 1).stream().findFirst()
                .map(HiringViews.Row::result).orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
    }
}
