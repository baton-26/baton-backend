package baton.batonback.job.application.query;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 게시판에는 자유 입력 원문과 학원·회원 상세를 읽지 않는다. */
public interface BoardViews {

    /** 역할 검사를 마친 검색 조건이다. 근무지 목록이 null이면 지역을 한정하지 않는다. */
    record Filter(List<String> regions, String subject, String grade, Integer weekday) {}

    /** 내부 ID는 자격과 하위 조건을 일괄 확인할 때만 사용한다. */
    record Row(UUID id, UUID academyId, int publicNo, Instant closesAt, String regionId,
            String workType, String payUnit, Long payMin, Long payMax, Integer minCareerMonths,
            LocalDate startOn, boolean startNegotiable) {}

    /** 강사에게만 표시하는 주간 근무 시간이다. */
    record Slot(int weekday, int startMin, int endMin) {}

    /** 개별 공고와 페이지 조회에 같은 공개 여부와 마감 조건을 적용한다. */
    List<Row> published(Integer number, Integer cursor, Filter filter, Instant now, int limit);

    /** 각 공고의 과목을 코드 순으로 반환한다. */
    Map<UUID, List<String>> subjects(List<UUID> ids);

    /** 강사용 수강 대상만 묶어 조회한다. */
    Map<UUID, List<String>> grades(List<UUID> ids);

    /** 요일·시작 시간 순으로 정렬한 강사용 시간표다. */
    Map<UUID, List<Slot>> slots(List<UUID> ids);
}
