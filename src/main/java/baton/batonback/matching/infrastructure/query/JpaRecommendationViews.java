package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.RecommendationViews;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.RecommendationRank;
import baton.batonback.matching.domain.policy.RecommendationRank.Gap;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 매칭 모듈 내부의 두 표만 조인하며 본인 조건을 모든 조회문에 적용한다. */
@Repository
@RequiredArgsConstructor
class JpaRecommendationViews implements RecommendationViews {

    private static final TypeReference<List<Gap>> GAPS = new TypeReference<>() {};
    private final EntityManager em;
    private final JsonMapper json;

    /** 열린 회차라도 응답 기한이 지난 순간부터 목록과 상세에서 제외한다. */
    @Override
    public List<Key> active(Viewer viewer, UUID matchId, Instant now) {
        String peer = viewer.owner() ? "m.instructor_id" : "m.owner_id";
        String byId = matchId == null ? "" : " and m.id = :match";
        // SQL 식별자는 인증된 역할에서만 결정하며 사용자 값은 모두 파라미터로 바인딩한다.
        var query = em.createNativeQuery("""
                select m.id, r.id, %s, r.match_grade, r.snapshot ->> 'gaps'
                from match_case m join match_round r on r.case_id=m.id
                where %s = :viewer and m.state='RESPONDING' and r.closed_at is null and r.expires_at > :now
                """.formatted(peer, party(viewer)) + byId, Object[].class)
                .setParameter("viewer", viewer.id()).setParameter("now", now);
        if (matchId != null) query.setParameter("match", matchId);
        List<?> rows = query.getResultList();
        return rows.stream().map(Object[].class::cast)
                .map(row -> new Key((UUID) row[0], (UUID) row[1], (UUID) row[2],
                        rank((UUID) row[1], (String) row[3], (String) row[4]))).toList();
    }

    /** 다른 회원의 회차나 존재하지 않는 커서는 같은 오류를 내도록 빈 결과를 돌려준다. */
    @Override
    public Optional<RecommendationRank> cursor(Viewer viewer, UUID roundId) {
        var row = (Object[]) em.createNativeQuery("""
                select r.match_grade, r.snapshot ->> 'gaps' from match_round r join match_case m on m.id=r.case_id
                where r.id=:round and r.snapshot ->> 'gaps' is not null and %s = :viewer
                """.formatted(party(viewer)), Object[].class).setParameter("round", roundId)
                .setParameter("viewer", viewer.id()).getSingleResultOrNull();
        return row == null ? Optional.empty() : Optional.of(rank(roundId, (String) row[0], (String) row[1]));
    }

    /** 선택된 최대 한 페이지의 조건만 복원한다. 조건 변경 후에도 추천 당시 사본을 사용한다. */
    @Override
    public Map<UUID, Content> contents(Viewer viewer, List<UUID> rounds) {
        if (rounds.isEmpty()) return Map.of();
        String intent = viewer.owner() ? "r.ownerIntent" : "r.instructorIntent";
        String member = viewer.owner() ? "m.ownerId" : "m.instructorId";
        var rows = em.createQuery("""
                select r.id, m.matchNo, r.sentAt, r.expiresAt, %s, r.snapshot
                from MatchRoundJpaEntity r join MatchCaseJpaEntity m on m.id=r.caseId
                where r.id in :ids and %s = :viewer and r.closedAt is null and m.state=RESPONDING
                """.formatted(intent, member), Object[].class)
                .setParameter("ids", rounds).setParameter("viewer", viewer.id()).getResultList();
        Map<UUID, Content> result = new HashMap<>();
        for (var row : rows) {
            result.put((UUID) row[0], new Content((Integer) row[1], (Instant) row[2], (Instant) row[3],
                    (String) row[4], json.readValue((String) row[5], AnonymousSnapshot.class)));
        }
        return result;
    }

    /** 저장한 차이만 읽어 추천 생성과 같은 순서로 비교한다. 조회의 동점 키는 불변 회차 ID다. */
    private RecommendationRank rank(UUID round, String grade, String gaps) {
        return new RecommendationRank(Grade.valueOf(grade), json.readValue(gaps, GAPS), round);
    }

    /** 역할과 일치하는 열에서만 현재 사용자를 찾는다. */
    private String party(Viewer viewer) {
        return viewer.owner() ? "m.owner_id" : "m.instructor_id";
    }

    /** 활성 재확인 상세에서만 바로 앞 대체 회차를 읽는다. 재추천 이전 사본은 노출하지 않는다. */
    @Override
    public Optional<Previous> previous(Viewer viewer, UUID roundId) {
        String member = viewer.owner() ? "m.ownerId" : "m.instructorId";
        var row = em.createQuery("""
                select r.changedSide, p.snapshot from MatchRoundJpaEntity r
                join MatchCaseJpaEntity m on m.id=r.caseId
                join MatchRoundJpaEntity p on p.caseId=r.caseId and p.roundNo=r.roundNo-1
                where r.id=:id and r.kind='RECONFIRM' and p.outcome='REPLACED'
                  and r.closedAt is null and %s=:viewer
                """.formatted(member), Object[].class).setParameter("id", roundId)
                .setParameter("viewer", viewer.id()).getSingleResultOrNull();
        if (row == null) return Optional.empty();
        return Optional.of(new Previous((String) row[0], json.readValue((String) row[1], AnonymousSnapshot.class)));
    }
}
