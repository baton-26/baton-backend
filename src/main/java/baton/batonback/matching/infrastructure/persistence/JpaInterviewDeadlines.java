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
}
