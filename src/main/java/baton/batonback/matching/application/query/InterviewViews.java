package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.InterviewAccess.Parties;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Slot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 본인이 참여한 면접의 현재 회차만 조회하는 계약이다. */
public interface InterviewViews {

    /** 면접 성사 시각이 같아도 한 건씩 이어서 조회할 수 있다. */
    record Cursor(Instant matchedAt, UUID roundId) {}

    /** 목록 조회에 필요한 내부 번호와 상태다. 장소와 연락처는 조회하지 않는다. */
    record Row(UUID id, UUID roundId, UUID job, UUID owner, UUID instructor, int matchNo,
            Instant matchedAt, String state, int version, UUID selectedSlotId, Instant instructorConfirmedAt,
            Instant ownerConfirmedAt, Instant firstConfirmedAt, String hiringOutcome) {

        /** 소유권과 회원 상태 확인에만 쓸 번호를 고른다. */
        Parties parties() {
            return new Parties(id, job, owner, instructor);
        }
    }

    /** 닫힌 면접도 이전 페이지의 기준으로 쓸 수 있게 성사된 본인 회차를 조회한다. */
    Optional<Cursor> cursor(Viewer viewer, UUID roundId);

    /** 상세 요청은 매칭 번호를 지정하고 목록은 기준점 다음부터 읽는다. */
    List<Row> active(Viewer viewer, UUID id, Cursor after, int limit);

    /** 신고에 필요한 성사 회차와 화면 표시용 익명 번호만 보낸다. */
    record ReportTarget(UUID caseId, UUID roundId, int matchNo, Instant matchedAt) {}

    /** 면접이 끝나거나 같은 상대와 다시 매칭돼도 과거 성사 회차는 별개로 찾는다. */
    List<ReportTarget> reportTargets(Viewer viewer, Cursor after, int limit, Instant cutoff);

    /** 신고한 회차의 양측 조건 버전이다. */
    record Versions(int job, int instructor, Instant endedAt) {}

    /** 다른 매칭에 속한 회차를 증거로 사용하지 않는다. */
    Optional<Versions> versions(UUID caseId, UUID roundId);

    /** 조회가 허용된 회차의 익명 조건을 한 번에 읽는다. */
    Map<UUID, AnonymousSnapshot> snapshots(List<UUID> rounds);

    /** 한 페이지의 현재 일정 후보만 시작 시각 순서로 조회한다. */
    Map<UUID, List<Slot>> slots(List<UUID> cases);

    /** 자기 면접을 진행할 원장에게만 따로 지정한 장소를 제공한다. */
    String ownerVenue(UUID owner, UUID caseId);

    /** 종료된 면접도 포함해 잠금 전에 필요한 공고와 양측 식별자만 읽는다. */
    Optional<Parties> parties(UUID caseId);

    /** 지금 성사된 회차의 면접 유지 안내만 시간 순서대로 읽는다. */
    List<ConditionNotice> conditionChanges(Viewer viewer, UUID id, UUID roundId);
}
