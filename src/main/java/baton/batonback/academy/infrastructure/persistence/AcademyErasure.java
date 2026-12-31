package baton.batonback.academy.infrastructure.persistence;

import baton.batonback.academy.api.AcademiesErased;
import baton.batonback.account.api.AccountRestricted;
import baton.batonback.account.api.MemberErasure;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 원본과 보완·재검수 각 회차의 사본, 정규화된 검색값을 함께 파기한다. */
@Repository
@RequiredArgsConstructor
class AcademyErasure {

    private final EntityManager em;
    private final ApplicationEventPublisher events;

    /** 공고와 매칭을 닫기 전에 원장, 학원 순으로 잠가 운영자 검수와 순서를 맞춘다. */
    @EventListener
    @Order(5)
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockBeforeClosing(AccountRestricted event) {
        if (event.owner() && event.withdrawn()) {
            em.createNativeQuery("select id from academy where owner_id=:owner order by id for update")
                    .setParameter("owner", event.member()).getResultList();
        }
    }

    /** 원래 탈퇴 트랜잭션 안에서만 실행해 중간 상태를 남기지 않는다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(MemberErasure event) {
        if (!event.owner()) {
            eraseCopies("instructor_id", List.of(event.member()), event);
            return;
        }
        var academies = em.createQuery("select a.id from AcademyJpaEntity a where a.ownerId=:owner order by a.id",
                UUID.class).setParameter("owner", event.member()).getResultList();
        if (academies.isEmpty()) return;
        em.createNativeQuery("""
                update academy set alias=null, name=null, name_key=null, region_id=null, contact=null,
                    contact_key=null, address=null, business_id=null, representative_name=null, opened_on=null,
                    verification_status='NOT_SUBMITTED', info_version=info_version+1, row_version=row_version+1
                where owner_id=:owner
                """).setParameter("owner", event.member()).executeUpdate();
        eraseCopies("academy_id", academies, event);
        events.publishEvent(new AcademiesErased(academies));
    }

    /** 과거 강사 검수도 같은 테이블에 있을 수 있다. 회차·결정·처리자만 유지한다. */
    private void eraseCopies(String column, List<UUID> ids, MemberErasure event) {
        em.createNativeQuery("""
                update verification_case set submitted_snapshot='{}', internal_note=null, erased_at=:at,
                    reason=case when reason is null then null else '파기됨' end, row_version=row_version+1
                where %s in (:ids) and erased_at is null
                """.formatted(column)).setParameter("ids", ids).setParameter("at", event.at()).executeUpdate();
    }
}
