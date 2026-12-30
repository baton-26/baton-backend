package baton.batonback.instructor.infrastructure.persistence;

import baton.batonback.account.api.MemberErasure;
import jakarta.persistence.EntityManager;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 강사 본인의 구직 조건, 자유문과 미가입 학원의 연락처 사본을 함께 지운다. */
@Repository
@RequiredArgsConstructor
class InstructorErasure {

    private final EntityManager em;

    /** 원래 탈퇴 트랜잭션 안에서만 실행해 중간 상태를 남기지 않는다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(MemberErasure event) {
        if (event.owner()) return;
        // 이미 진행한 면접에 필요한 잠금 대상은 유지하고 재추천할 수 없는 빈 프로필로 만든다.
        em.createNativeQuery("""
                update instructor_profile set search_status='PAUSED', career_months=null, term_type=null,
                    available_from=null, start_negotiable=false, available_until=null, work_types='{}',
                    min_hourly_pay=null, min_monthly_pay=null, min_lesson_pay=null, extra_duties='{}',
                    other_subject_name=null, intro=null, schedule_note=null, adjustments='{}',
                    condition_version=condition_version+1, completed_at=null, updated_at=:at
                where account_id=:id
                """).setParameter("id", event.member()).setParameter("at", event.at()).executeUpdate();
        for (String table : List.of("instructor_region", "instructor_slot",
                "instructor_subject_grade", "instructor_excluded_academy")) {
            em.createNativeQuery("delete from " + table + " where instructor_id=:id")
                    .setParameter("id", event.member()).executeUpdate();
        }
    }
}
