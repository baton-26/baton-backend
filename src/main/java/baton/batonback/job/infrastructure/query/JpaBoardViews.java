package baton.batonback.job.infrastructure.query;

import baton.batonback.job.application.query.BoardViews;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 과목·학년·시간의 개수와 무관하게 공고 한 건을 한 행으로 가져온다. */
@Repository
@RequiredArgsConstructor
class JpaBoardViews implements BoardViews {

    private final EntityManager em;

    /** 자동 중지 작업이 늦어도 서버 시각을 기준으로 마감한 공고를 제외한다. */
    @Override
    public List<Row> published(Integer number, Integer cursor, Filter filter, Instant now, int limit) {
        String hql = """
                select j.id, j.academyId, j.publicNo, j.closesAt, j.workRegionId, j.workType,
                       j.payUnit, j.payMin, j.payMax, j.minCareerMonths, j.startOn, j.startNegotiable
                from JobRequestJpaEntity j
                where j.status = OPEN and j.boardVisible = true and j.closesAt > :now
                """;
        if (number != null) hql += " and j.publicNo = :number";
        if (cursor != null) hql += " and j.publicNo < :cursor";
        if (filter.regions() != null) hql += " and j.workRegionId in :regions";
        if (filter.subject() != null) hql += " and :subject member of j.subjects";
        if (filter.grade() != null) hql += " and :grade member of j.grades";
        if (filter.weekday() != null) hql += " and exists (select 1 from j.slots s where s.weekday = :weekday)";
        var query = em.createQuery(hql + " order by j.publicNo desc", Row.class)
                .setParameter("now", now).setMaxResults(limit);
        if (number != null) query.setParameter("number", number);
        if (cursor != null) query.setParameter("cursor", cursor);
        if (filter.regions() != null) query.setParameter("regions", filter.regions());
        if (filter.subject() != null) query.setParameter("subject", filter.subject());
        if (filter.grade() != null) query.setParameter("grade", filter.grade());
        if (filter.weekday() != null) query.setParameter("weekday", filter.weekday().shortValue());
        return query.getResultList();
    }

    /** 과목명 직접 입력란은 조회하지 않는다. */
    @Override
    public Map<UUID, List<String>> subjects(List<UUID> ids) {
        return codes(ids, "select j.id, c from JobRequestJpaEntity j join j.subjects c");
    }

    /** 강사용 학년 코드만 조회한다. */
    @Override
    public Map<UUID, List<String>> grades(List<UUID> ids) {
        return codes(ids, "select j.id, c from JobRequestJpaEntity j join j.grades c");
    }

    /** 한 페이지에 속한 공고 ID만 바인딩하고 공고별 정렬을 유지한다. */
    private Map<UUID, List<String>> codes(List<UUID> ids, String projection) {
        var result = new HashMap<UUID, List<String>>();
        var rows = em.createQuery(projection + " where j.id in :ids order by c", Object[].class)
                .setParameter("ids", ids).getResultList();
        for (var row : rows) {
            result.computeIfAbsent((UUID) row[0], key -> new ArrayList<>()).add((String) row[1]);
        }
        return result;
    }

    /** 공고별로 근무 시간만 가져와 본문과 다른 조건의 중복을 방지한다. */
    @Override
    public Map<UUID, List<Slot>> slots(List<UUID> ids) {
        var result = new HashMap<UUID, List<Slot>>();
        var rows = em.createQuery("""
                select j.id, s.weekday, s.startMin, s.endMin from JobRequestJpaEntity j join j.slots s
                where j.id in :ids order by s.weekday, s.startMin
                """, Object[].class).setParameter("ids", ids).getResultList();
        for (var row : rows) {
            var slot = new Slot((short) row[1], (short) row[2], (short) row[3]);
            result.computeIfAbsent((UUID) row[0], key -> new ArrayList<>()).add(slot);
        }
        return result;
    }
}
