package baton.batonback.matching.application.query;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.matching.application.query.InterviewResult.Detail;
import baton.batonback.matching.application.query.InterviewResult.Summary;
import baton.batonback.matching.application.query.InterviewViews.ReportTarget;
import baton.batonback.matching.application.query.InterviewViews.Row;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.MatchPrivacy;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 자격 검사와 실제 일정 조회가 같은 시점의 매칭을 보도록 한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class InterviewQuery {

    private final InterviewViews views;
    private final InterviewAccess access;
    private final OwnedAcademies academies;
    private final Clock clock;

    /** 현재 일정과 별개로 본인 회차 중 신고 기한이 남은 건만 반환한다. */
    public Slice<ReportTarget> reportTargets(CurrentUser user, UUID cursor, int size) {
        var viewer = Viewer.from(user);
        int limit = Slice.limit(size);
        var rows = views.reportTargets(viewer, cursorOf(viewer, cursor), limit, clock.instant().minus(MatchPrivacy.REPORT));
        return Slice.from(rows, size, ReportTarget::roundId);
    }

    /** 최근 성사된 순서로 조회하고, 접근이 제한된 면접은 건너뛰어 페이지를 채운다. */
    public Slice<Summary> list(CurrentUser user, UUID cursor, int size) {
        var viewer = Viewer.from(user);
        int limit = Slice.limit(size);
        var after = cursorOf(viewer, cursor);
        var now = clock.instant();
        List<Row> visible = new ArrayList<>();
        var rechecking = new HashSet<UUID>();
        while (visible.size() < limit) {
            var rows = views.active(viewer, null, after, limit);
            var allowed = access.schedules(viewer.id(), rows.stream().map(Row::parties).toList(), now);
            for (var row : rows) {
                var permission = allowed.get(row.id());
                if (permission == null) continue;
                visible.add(row);
                if (permission.underReview()) rechecking.add(row.id());
            }
            if (rows.size() < limit) break;
            var last = rows.getLast();
            after = new InterviewViews.Cursor(last.matchedAt(), last.roundId());
        }
        var page = Slice.from(visible, size, Row::roundId);
        var snapshots = views.snapshots(page.items().stream().map(Row::roundId).toList());
        var slots = views.slots(page.items().stream().map(Row::id).toList());
        var items = page.items().stream().map(row -> InterviewResult.summary(row, snapshots.get(row.roundId()),
                slots.getOrDefault(row.id(), List.of()), now, rechecking.contains(row.id()))).toList();
        return new Slice<>(items, page.nextCursor());
    }

    /** 다른 회원의 커서로 본인 목록의 위치를 지정할 수 없다. */
    private InterviewViews.Cursor cursorOf(Viewer viewer, UUID cursor) {
        return cursor == null ? null : views.cursor(viewer, cursor)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.REQUEST_INVALID));
    }

    /** 강사는 장소를 전혀 조회하지 않는다. 원장에게만 공고를 등록한 학원의 주소를 기본값으로 제공한다. */
    public Detail detail(CurrentUser user, UUID id) {
        var viewer = Viewer.from(user);
        var row = views.active(viewer, id, null, 1).stream().findFirst()
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var now = clock.instant();
        var permission = access.schedules(viewer.id(), List.of(row.parties()), now).get(id);
        if (permission == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var snapshot = views.snapshots(List.of(row.roundId())).get(row.roundId());
        var slots = views.slots(List.of(id)).getOrDefault(id, List.of());
        var summary = InterviewResult.summary(row, snapshot, slots, now, permission.underReview());
        var job = RecommendationResult.job(snapshot);
        var teacher = RecommendationResult.instructor(snapshot);
        var changes = views.conditionChanges(viewer, id, row.roundId());
        if (!viewer.owner()) return new InterviewResult.InstructorDetail(summary, job, teacher, changes);

        // 기존 익명 조건은 유지하되 재검수 중에는 원장 화면에도 장소나 기본 주소를 불러오지 않는다.
        if (permission.underReview()) return new InterviewResult.OwnerDetail(summary, job, teacher, null, changes);
        var venue = views.ownerVenue(viewer.id(), id);
        if (venue == null) venue = academies.interviewAddress(viewer.id(), permission.academyId());
        return new InterviewResult.OwnerDetail(summary, job, teacher, venue, changes);
    }
}
