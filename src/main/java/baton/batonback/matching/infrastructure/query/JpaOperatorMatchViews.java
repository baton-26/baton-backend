package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.OperatorMatchViews;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 매칭별 최신 추천 회차와 현재 면접만 결합한 운영 조회다. */
@Repository
@RequiredArgsConstructor
class JpaOperatorMatchViews implements OperatorMatchViews {

    // 미진행 후 재조율은 종료된 회차에 기록되므로 다음 회차의 시작으로 읽는다.
    // 자유 입력 메모·안내나 단순 열람은 이 목록에 포함하지 않는다.
    private static final String LAST_ACTION = """
            select max(p.occurred_at) from progress_event p where p.case_id=m.id and (
                (p.event_type='MATCHED' and p.details->>'roundId'=cast(r.id as text))
                or (p.event_type in ('SLOTS_PROPOSED','SLOT_SELECTED','OTHER_SLOTS_REQUESTED',
                                     'INTERVIEW_RESCHEDULED','SLOTS_EXPIRED')
                    and p.details->>'scheduleVersion'=cast(i.schedule_version as text))
                or (p.event_type='INTERVIEW_ATTENDANCE' and p.details->>'next'='RESCHEDULE'
                    and p.details->>'scheduleVersion'=cast(i.schedule_version-1 as text))
            )
            """;

    // 확정 후보의 유효한 두 확인 시각까지 대조한다. 지난 회차 후보는 연결하지 않는다.
    private static final String CURRENT = """
            select m.id, m.job_request_id, m.match_no, r.round_no,
                   case when m.state='CLOSED' then 'CLOSED'
                        when m.state='RESPONDING' then 'RESPONDING'
                        when i.held_status='HELD' then 'HIRING'
                        when i.state='CONFIRMED' then 'CONFIRMED'
                        else 'SCHEDULING' end as stage,
                   m.hiring_outcome, i.schedule_version, s.id as slot_id, s.start_at, s.end_at, i.held_status,
                   case when m.state='INTERVIEWING' and i.state='SCHEDULING' then
                       coalesce((%s), r.closed_at)
                   end as waiting_since
            from match_case m
            join lateral (select id, round_no, outcome, closed_at from match_round where case_id=m.id
                          order by round_no desc limit 1) r on true
            left join interview i on i.case_id=m.id and r.outcome='MATCHED'
            left join interview_slot s on s.case_id=i.case_id and s.schedule_version=i.schedule_version
                 and s.id=i.selected_slot_id and i.owner_confirmed_at is not null
                 and i.instructor_confirmed_at is not null and i.state in ('CONFIRMED','CLOSED')
            """.formatted(LAST_ACTION);

    private final EntityManager em;

    /** 두 시각 비교를 필터와 표시에서 공유해 경계 시각에 다른 결과가 나오지 않게 한다. */
    @Override
    public List<Row> find(Filter filter, int limit) {
        String sql = """
                with current_match as (%s), flags as (
                    select c.*, coalesce(c.waiting_since <= :cutoff, false) as delayed,
                           coalesce(c.end_at <= :now, false) as past
                    from current_match c
                )
                select * from flags where true
                """.formatted(CURRENT);
        if (filter.id() != null) sql += " and id=:id";
        if (filter.jobId() != null) sql += " and job_request_id=:job";
        if (filter.matchNo() != null) sql += " and match_no=:number";
        if (filter.stage() != null) sql += " and stage=:stage";
        if (filter.delayed() != null) sql += " and delayed=:delayed";
        if (filter.past() != null) sql += " and past=:past";
        if (filter.cursor() != null) sql += " and id>:cursor";
        var query = em.createNativeQuery(sql + " order by id", Row.class)
                .setParameter("cutoff", filter.delayCutoff()).setParameter("now", filter.now());
        if (filter.id() != null) query.setParameter("id", filter.id());
        if (filter.jobId() != null) query.setParameter("job", filter.jobId());
        if (filter.matchNo() != null) query.setParameter("number", filter.matchNo());
        if (filter.stage() != null) query.setParameter("stage", filter.stage().name());
        if (filter.delayed() != null) query.setParameter("delayed", filter.delayed());
        if (filter.past() != null) query.setParameter("past", filter.past());
        if (filter.cursor() != null) query.setParameter("cursor", filter.cursor());
        List<?> rows = query.setMaxResults(limit).getResultList();
        return rows.stream().map(Row.class::cast).toList();
    }

    /** {@inheritDoc} */
    @Override
    public List<Event> history(UUID caseId, int limit) {
        List<?> events = em.createNativeQuery("""
                select event_type, occurred_at from progress_event
                where case_id=:id order by occurred_at desc, id desc
                """).setParameter("id", caseId).setMaxResults(limit).getResultList();
        return events.stream().map(Object[].class::cast)
                .map(row -> new Event((String) row[0], (Instant) row[1])).toList();
    }
}
