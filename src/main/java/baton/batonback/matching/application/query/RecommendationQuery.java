package baton.batonback.matching.application.query;

import baton.batonback.account.api.RecommendationAccounts;
import baton.batonback.matching.application.query.RecommendationResult.Detail;
import baton.batonback.matching.application.query.RecommendationResult.Summary;
import baton.batonback.matching.application.query.RecommendationViews.Key;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.ConnectionRestrictions;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 같은 조회 시점의 권한, 정렬 정보와 조건 사본으로 본인 추천만 제공한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class RecommendationQuery {

    private static final int ACCESS_BATCH = 200;
    private final RecommendationViews views;
    private final RecommendationAccounts accounts;
    private final ConnectionRestrictions restrictions;
    private final Clock clock;

    /** 전체에 같은 순서를 적용하고 차단된 상대를 건너뛰어 한 페이지를 채운다. */
    public Slice<Summary> list(CurrentUser user, UUID cursor, int size) {
        int limit = Slice.limit(size);
        var viewer = Viewer.from(user);
        var now = clock.instant();
        var anchor = cursor == null ? null : views.cursor(viewer, cursor)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.REQUEST_INVALID));
        var sorted = views.active(viewer, null, now).stream()
                .filter(key -> anchor == null || key.rank().compareTo(anchor) > 0)
                .sorted(Comparator.comparing(Key::rank)).toList();

        List<Key> visible = new ArrayList<>();
        for (int i = 0; i < sorted.size() && visible.size() < limit; i += ACCESS_BATCH) {
            var batch = sorted.subList(i, Math.min(i + ACCESS_BATCH, sorted.size()));
            visible.addAll(allowed(viewer, batch, now));
        }
        var page = Slice.from(visible, size, Key::roundId);
        var data = views.contents(viewer, page.items().stream().map(Key::roundId).toList());
        var items = page.items().stream().map(key -> RecommendationResult.summary(key, data.get(key.roundId()))).toList();
        return new Slice<>(items, page.nextCursor());
    }

    /** 존재하지 않는 매칭과 권한이 없거나 기한이 지난 추천을 같은 오류로 처리한다. */
    public Detail detail(CurrentUser user, UUID matchId) {
        var viewer = Viewer.from(user);
        var now = clock.instant();
        var key = allowed(viewer, views.active(viewer, matchId, now), now).stream().findFirst()
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var data = views.contents(viewer, List.of(key.roundId()));
        var previous = views.previous(viewer, key.roundId()).orElse(null);
        return RecommendationResult.detail(key, data.get(key.roundId()), previous);
    }

    /** 추천 후 생긴 차단·정지·탈퇴도 반영한다. 모집·구직 중지는 기존 추천을 닫지 않는다. */
    private List<Key> allowed(Viewer viewer, List<Key> keys, Instant now) {
        if (keys.isEmpty()) return List.of();
        var peers = keys.stream().map(Key::peer).distinct().toList();
        var eligible = new HashSet<>(viewer.owner()
                ? accounts.activeInstructors(peers) : accounts.activeOwners(peers));
        eligible.removeAll(restrictions.blocked(viewer.id(), peers, now));
        var members = new ArrayList<>(peers);
        members.add(viewer.id());
        var suspended = restrictions.suspended(members, now);
        if (suspended.contains(viewer.id())) return List.of();
        eligible.removeAll(suspended);
        return keys.stream().filter(key -> eligible.contains(key.peer())).toList();
    }
}
