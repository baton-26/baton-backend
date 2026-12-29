package baton.batonback.job.application.query;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.job.application.query.BoardViews.Filter;
import baton.batonback.job.application.query.BoardViews.Row;
import baton.batonback.job.application.query.BoardViews.Slot;
import baton.batonback.job.domain.JobConditions;
import baton.batonback.platform.CurrentUser;
import baton.batonback.region.api.BoardAreas;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 공고 공개 상태와 하위 조건을 같은 시점으로 읽고 역할에 허용된 필드만 조립한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class BoardQuery {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final BoardViews views;
    private final BoardAreas areas;
    private final OwnedAcademies academies;
    private final Clock clock;

    /** 게시판에서 허용하는 검색 조건이다. */
    public record Search(String districtId, String subject, String workRegionId, String grade, Integer weekday) {}

    /** 비회원과 원장 응답에는 강사 전용 항목 자체가 없다. */
    public sealed interface Entry permits Summary, InstructorEntry {}

    /** 학원 ID·공고 UUID와 원장 입력 문구를 노출하지 않는 공개 요약이다. */
    public record Summary(int publicNo, long daysLeft, String districtId, String districtName,
            List<String> subjects, String workType, String payUnit, Long payMin, Long payMax) implements Entry {}

    /** 강사에게만 허용되는 세부 근무 조건이다. */
    public record Teaching(String workRegionId, String locality, List<String> grades, List<Slot> slots,
            Integer minCareerMonths, LocalDate startOn, boolean startNegotiable) {}

    /** 요약 필드는 모든 역할이 같은 위치에서 받고 강사만 teaching을 추가로 받는다. */
    public record InstructorEntry(@JsonUnwrapped Summary summary, Teaching teaching) implements Entry {}

    /** 숨김 처리된 공고가 있으면 공개 가능한 행으로 채운 뒤 다음 커서를 정한다. */
    public Slice<Entry> list(CurrentUser user, Search search, Integer cursor, int size) {
        boolean instructor = instructor(user);
        int limit = Slice.limit(size);
        if (cursor != null && cursor < 1) throw invalid();
        var filter = filter(search, instructor);
        var now = clock.instant();
        var rows = new ArrayList<Row>();
        while (rows.size() < limit) {
            var batch = views.published(null, cursor, filter, now, limit);
            if (batch.isEmpty()) break;
            var eligible = academies.boardEligible(batch.stream().map(Row::academyId).distinct().toList());
            batch.stream().filter(row -> eligible.contains(row.academyId())).forEach(rows::add);
            if (batch.size() < limit) break;
            cursor = batch.getLast().publicNo();
        }
        var page = rows.subList(0, Math.min(size, rows.size()));
        String next = rows.size() > size ? Integer.toString(page.getLast().publicNo()) : null;
        return new Slice<>(entries(page, instructor, now), next);
    }

    /** 목록과 같은 필터를 적용해 비공개 번호와 없는 번호를 구분하지 않는다. */
    public Entry detail(CurrentUser user, int publicNo) {
        var now = clock.instant();
        var rows = views.published(publicNo, null, new Filter(null, null, null, null), now, 1);
        if (rows.isEmpty() || academies.boardEligible(List.of(rows.getFirst().academyId())).isEmpty()) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return entries(rows, instructor(user), now).getFirst();
    }

    /** 세부 조건의 검색 결과 개수로도 비공개 정보를 유추할 수 없도록 조회 전에 검사한다. */
    private Filter filter(Search search, boolean instructor) {
        if (!instructor && (search.workRegionId() != null || search.grade() != null || search.weekday() != null)) {
            throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        }
        JobConditions.validateBoardCodes(search.subject(), search.grade());
        if (search.weekday() != null && (search.weekday() < 1 || search.weekday() > 7)) throw invalid();
        List<String> regions = null;
        if (search.districtId() != null) {
            regions = areas.children(search.districtId());
            if (regions.isEmpty()) throw invalid();
        }
        if (search.workRegionId() != null) {
            String id = search.workRegionId();
            boolean supported = regions == null ? areas.areas(List.of(id)).containsKey(id) : regions.contains(id);
            if (!supported) throw invalid();
            regions = List.of(id);
        }
        return new Filter(regions, search.subject(), search.grade(), search.weekday());
    }

    /** 한 페이지씩 묶어 조회하며 요약 요청에서는 학년과 시간표를 읽지 않는다. */
    private List<Entry> entries(List<Row> rows, boolean instructor, Instant now) {
        if (rows.isEmpty()) return List.of();
        var ids = rows.stream().map(Row::id).toList();
        var locations = areas.areas(rows.stream().map(Row::regionId).distinct().toList());
        var subjects = views.subjects(ids);
        Map<UUID, List<String>> grades = instructor ? views.grades(ids) : Map.of();
        Map<UUID, List<Slot>> slots = instructor ? views.slots(ids) : Map.of();
        var today = LocalDate.ofInstant(now, SEOUL);
        var result = new ArrayList<Entry>();
        for (var row : rows) {
            var area = locations.get(row.regionId());
            long remaining = ChronoUnit.DAYS.between(today, LocalDate.ofInstant(row.closesAt(), SEOUL));
            var summary = new Summary(row.publicNo(), remaining, area.districtId(), area.districtName(),
                    subjects.get(row.id()), row.workType(), row.payUnit(), row.payMin(), row.payMax());
            if (instructor) {
                var teaching = new Teaching(area.id(), area.name(), grades.get(row.id()), slots.get(row.id()),
                        row.minCareerMonths(), row.startOn(), row.startNegotiable());
                result.add(new InstructorEntry(summary, teaching));
            } else {
                result.add(summary);
            }
        }
        return List.copyOf(result);
    }

    /** 인증 필터가 검증한 강사 권한에만 상세 조건을 허용한다. */
    private boolean instructor(CurrentUser user) {
        return user != null && "INSTRUCTOR".equals(user.role());
    }

    /** 잘못된 필터 값은 원문을 돌려주지 않는다. */
    private BusinessException invalid() {
        return new BusinessException(CommonErrorCode.REQUEST_INVALID);
    }
}
