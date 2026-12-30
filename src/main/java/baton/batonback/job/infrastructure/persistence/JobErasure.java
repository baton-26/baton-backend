package baton.batonback.job.infrastructure.persistence;

import baton.batonback.academy.api.AcademiesErased;
import baton.batonback.job.api.JobsErased;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 종료된 공고와 초안에서 원장이 입력한 원문, 조건 및 이전 값만 지운다. */
@Repository
@RequiredArgsConstructor
class JobErasure {

    private final EntityManager em;
    private final ApplicationEventPublisher events;

    /** 원래 탈퇴 트랜잭션 안에서만 실행해 중간 상태를 남기지 않는다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(AcademiesErased event) {
        var jobs = em.createQuery("select j.id from JobRequestJpaEntity j where j.academyId in :ids",
                UUID.class).setParameter("ids", event.academies()).getResultList();
        if (jobs.isEmpty()) return;
        em.createNativeQuery("""
                update job_request set status='CLOSED', board_visible=false, title=null, headcount=null,
                    duty_note=null, extra_note=null, other_subject_name=null, work_region_id=null, work_type=null,
                    pay_unit=null, pay_min=null, pay_max=null, term_type=null, start_on=null, end_on=null,
                    start_negotiable=false, closes_at=null, min_career_months=null, extra_duties='{}',
                    adjustments='{}', row_version=row_version+1 where id in (:ids)
                """).setParameter("ids", jobs).executeUpdate();
        for (String table : List.of("job_subject", "job_grade", "job_slot")) {
            em.createNativeQuery("delete from " + table + " where job_request_id in (:ids)")
                    .setParameter("ids", jobs).executeUpdate();
        }
        em.createNativeQuery("update job_event set changes=null where job_request_id in (:ids) and changes is not null")
                .setParameter("ids", jobs).executeUpdate();
        events.publishEvent(new JobsErased(jobs));
    }
}
