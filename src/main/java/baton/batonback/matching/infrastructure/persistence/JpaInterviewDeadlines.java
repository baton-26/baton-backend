package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.application.port.InterviewDeadlines;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 만료된 일정 회차를 조회한다. 처리한 회차가 다음 페이지의 위치에 영향을 주지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaInterviewDeadlines implements InterviewDeadlines {

    private final EntityManager em;

    /** 응답 기한과 면접 후보 기한은 독립적으로 실행한다. */
    @Override
    public boolean tryStart() {
        return Boolean.TRUE.equals(em.createNativeQuery("""
                select pg_try_advisory_xact_lock(hashtext('baton.matching'), hashtext('interview-deadlines'))
                """).getSingleResult());
    }

    /** 마지막 시작 시각이 없는 미제시 면접은 비교를 통과하지 않는다. */
    @Override
    public List<Target> due(Instant cutoff, UUID after, int limit) {
        String cursor = after == null ? "" : " and i.case_id > :after";
        var query = em.createNativeQuery("""
                select i.case_id, i.schedule_version from interview i join match_case m on m.id = i.case_id
                where i.state = 'SCHEDULING' and m.state = 'INTERVIEWING'
                  and (select max(s.start_at) from interview_slot s
                       where s.case_id = i.case_id and s.schedule_version = i.schedule_version) <= :cutoff
                  and not exists (select 1 from progress_event p
                       where p.case_id = i.case_id and p.event_type = 'SLOTS_EXPIRED'
                       and p.details->>'scheduleVersion' = cast(i.schedule_version as text))
                """ + cursor + " order by i.case_id", Target.class)
                .setParameter("cutoff", cutoff).setMaxResults(limit);
        if (after != null) query.setParameter("after", after);
        List<?> rows = query.getResultList();
        return rows.stream().map(Target.class::cast).toList();
    }

    /** 이미 안내한 보류 건과 이의가 있거나 확정된 채용은 건너뛴다. */
    @Override
    public List<UUID> hiringDue(Instant cutoff, Instant remindBefore, UUID after, int limit) {
        String cursor = after == null ? "" : " and m.id > :after";
        var query = em.createNativeQuery("""
                select m.id from match_case m join interview i on m.id=i.case_id
                where m.state='INTERVIEWING' and i.held_status='HELD'
                    and ((m.hiring_outcome='UNDECIDED' and m.result_reported_at <= :remind
                        and not exists (select 1 from progress_event p where p.case_id=m.id
                            and p.event_type='RESULT_RECORD_REQUEST'))
                    or (m.hiring_outcome='HIRED' and m.hiring_confirm_due_at <= :cutoff
                        and m.hiring_confirmed_at is null and m.hiring_disputed_at is null
                        and m.hiring_dispute_reviewed_at is null))
                """ + cursor + " order by m.id", UUID.class)
                .setParameter("cutoff", cutoff).setParameter("remind", remindBefore).setMaxResults(limit);
        if (after != null) query.setParameter("after", after);
        List<?> rows = query.getResultList();
        return rows.stream().map(UUID.class::cast).toList();
    }
}
