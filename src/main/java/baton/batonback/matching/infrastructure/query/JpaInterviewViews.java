package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.ConditionNotice;
import baton.batonback.matching.application.query.InterviewAccess.Parties;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Slot;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 성사된 추천의 익명 조건과 현재 일정만 조회한다. 장소는 별도 원장 조회로 분리한다. */
@Repository
@RequiredArgsConstructor
class JpaInterviewViews implements InterviewViews {

    // 이전 매칭의 종료 시각은 재추천 시 고정한다. 자동 확정이 늦으면 원래 응답 기한을 사용한다.
    private static final String END = """
            coalesce(r.archivedAt, m.closedAt,
                case when m.hiringOutcome='HIRED' and m.hiringDisputedAt is null
                     and m.hiringDisputeReviewedAt is null then m.hiringConfirmDueAt else null end)
            """;
    private final EntityManager em;
    private final JsonMapper json;

    /** 현재 면접 행이 교체된 뒤에도 당시 양측이 희망한 회차를 정확히 지목할 수 있다. */
    @Override
    public List<ReportTarget> reportTargets(Viewer viewer, Cursor after, int limit, Instant cutoff) {
        String cursor = after == null ? "" : " and (r.closedAt, r.id) < (:time, :round)";
        var query = em.createQuery("""
                select m.id, r.id, m.matchNo, r.closedAt
                from MatchRoundJpaEntity r join MatchCaseJpaEntity m on m.id = r.caseId
                where %s = :viewer and r.outcome = 'MATCHED' and r.closedAt is not null
                  and r.ownerIntent = 'WANT' and r.instructorIntent = 'WANT'
                  and (%s is null or %s > :cutoff)
                """.formatted(party(viewer), END, END) + cursor + " order by r.closedAt desc, r.id desc", ReportTarget.class)
                .setParameter("viewer", viewer.id()).setParameter("cutoff", cutoff).setMaxResults(limit);
        if (after != null) query.setParameter("time", after.matchedAt()).setParameter("round", after.roundId());
        return query.getResultList();
    }

    /** 현재 버전이 아닌 신고자가 지목한 추천 회차의 두 버전을 읽는다. */
    @Override
    public Optional<Versions> versions(UUID caseId, UUID roundId) {
        return Optional.ofNullable(em.createQuery("""
                select r.jobVersion,r.instructorVersion,%s from MatchRoundJpaEntity r
                join MatchCaseJpaEntity m on m.id=r.caseId
                where r.caseId=:caseId and r.id=:roundId
                """.formatted(END), Versions.class).setParameter("caseId", caseId).setParameter("roundId", roundId)
                .setLockMode(LockModeType.PESSIMISTIC_READ).getSingleResultOrNull());
    }

    /** 역할에 맞는 당사자만 이전 페이지의 기준점을 가져올 수 있다. */
    @Override
    public Optional<Cursor> cursor(Viewer viewer, UUID roundId) {
        return Optional.ofNullable(em.createQuery("""
                select r.closedAt, r.id from MatchRoundJpaEntity r join MatchCaseJpaEntity m on m.id = r.caseId
                where r.id = :round and r.outcome = 'MATCHED' and %s = :viewer
                """.formatted(party(viewer)), Cursor.class).setParameter("round", roundId)
                .setParameter("viewer", viewer.id()).getSingleResultOrNull());
    }

    /** 예전 추천이 성사된 적이 있어도 현재 회차에서 양측이 희망한 경우에만 표시한다. */
    @Override
    public List<Row> active(Viewer viewer, UUID id, Cursor after, int limit) {
        String filter = id == null ? "" : " and m.id = :id";
        String cursor = after == null ? "" : " and (r.closedAt, r.id) < (:time, :round)";
        var query = em.createQuery("""
                select m.id, r.id, m.jobRequestId, m.ownerId, m.instructorId, m.matchNo,
                       r.closedAt, i.state, i.scheduleVersion, i.selectedSlotId, i.instructorConfirmedAt,
                       i.ownerConfirmedAt, i.firstConfirmedAt, m.hiringOutcome
                from MatchCaseJpaEntity m join InterviewJpaEntity i on i.caseId = m.id
                    join MatchRoundJpaEntity r on r.caseId = m.id
                where %s = :viewer and m.state = INTERVIEWING and i.state in ('SCHEDULING', 'CONFIRMED')
                  and r.outcome = 'MATCHED' and r.ownerIntent = 'WANT' and r.instructorIntent = 'WANT'
                  and r.roundNo = (select max(latest.roundNo) from MatchRoundJpaEntity latest where latest.caseId = m.id)
                """.formatted(party(viewer)) + filter + cursor + " order by r.closedAt desc, r.id desc", Row.class)
                .setParameter("viewer", viewer.id()).setMaxResults(limit);
        if (id != null) query.setParameter("id", id);
        if (after != null) query.setParameter("time", after.matchedAt()).setParameter("round", after.roundId());
        return query.getResultList();
    }

    /** 후속 공고·프로필 편집과 무관하게 성사 시점의 구조화된 조건을 읽는다. */
    @Override
    public Map<UUID, AnonymousSnapshot> snapshots(List<UUID> rounds) {
        if (rounds.isEmpty()) return Map.of();
        var rows = em.createQuery("""
                select r.id, r.snapshot from MatchRoundJpaEntity r where r.id in :ids
                """, Object[].class).setParameter("ids", rounds).getResultList();
        Map<UUID, AnonymousSnapshot> result = new HashMap<>();
        for (var row : rows) {
            String snapshot = (String) row[1];
            if (!json.readTree(snapshot).path("erased").asBoolean(false)) {
                result.put((UUID) row[0], json.readValue(snapshot, AnonymousSnapshot.class));
            }
        }
        return result;
    }

    /** 조회에 필요 없는 제시자 번호는 선택하지 않는다. */
    @Override
    public Map<UUID, List<Slot>> slots(List<UUID> cases) {
        if (cases.isEmpty()) return Map.of();
        var rows = em.createQuery("""
                select s.caseId, s.id, s.startAt, s.endAt from InterviewSlotJpaEntity s
                join InterviewJpaEntity i on i.caseId = s.caseId and i.scheduleVersion = s.scheduleVersion
                where s.caseId in :cases order by s.caseId, s.startAt
                """, Object[].class).setParameter("cases", cases).getResultList();
        Map<UUID, List<Slot>> result = new HashMap<>();
        for (var row : rows) {
            var time = new Time((Instant) row[2], (Instant) row[3]);
            result.computeIfAbsent((UUID) row[0], ignored -> new ArrayList<>()).add(new Slot((UUID) row[1], time));
        }
        return result;
    }

    /** 강사의 목록과 상세에서는 이 조회를 실행하지 않는다. */
    @Override
    public String ownerVenue(UUID owner, UUID caseId) {
        return em.createQuery("""
                select i.venue from InterviewJpaEntity i join MatchCaseJpaEntity m on m.id = i.caseId
                where m.id = :case and m.ownerId = :owner
                """, String.class).setParameter("case", caseId).setParameter("owner", owner).getSingleResult();
    }

    /** 클라이언트가 역할이나 임의의 열 이름을 지정할 수 없다. */
    private String party(Viewer viewer) {
        return viewer.owner() ? "m.ownerId" : "m.instructorId";
    }

    /** 잠금 대기 전의 엔티티가 영속성 컨텍스트에 남지 않도록 식별자만 조회한다. */
    @Override
    public Optional<Parties> parties(UUID caseId) {
        return Optional.ofNullable(em.createQuery("""
                select m.id, m.jobRequestId, m.ownerId, m.instructorId from MatchCaseJpaEntity m
                where m.id=:id
                """, Parties.class).setParameter("id", caseId).getSingleResultOrNull());
    }

    /** 현재 성사 회차의 공개용 변경 내역만 읽는다. 이전 면접과 운영 메모는 제외한다. */
    @Override
    public List<ConditionNotice> conditionChanges(Viewer viewer, UUID id, UUID roundId) {
        String party = viewer.owner() ? "m.owner_id" : "m.instructor_id";
        List<?> rows = em.createNativeQuery("""
                select e.details ->> 'change' from progress_event e join match_case m on m.id=e.case_id
                where e.case_id=:id and e.event_type='CONDITION_CHANGE_NOTICE' and e.visibility='PARTIES'
                  and e.details ->> 'roundId'=:round and e.details ->> 'change' is not null and %s=:viewer
                order by e.occurred_at, e.id
                """.formatted(party), String.class).setParameter("id", id)
                .setParameter("round", roundId.toString()).setParameter("viewer", viewer.id()).getResultList();
        return rows.stream().map(value -> json.readValue((String) value, ConditionNotice.class)).toList();
    }
}
