package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.account.api.MemberErasure;
import baton.batonback.job.api.JobsErased;
import baton.batonback.matching.application.port.MatchCleanup;
import baton.batonback.matching.infrastructure.ProgressPrivacy;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 매칭의 원문은 파기해도 별도로 접수한 신고와 진행 중인 이의 심사 결과는 덮어쓰지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaMatchCleanup implements MatchCleanup {

    private final EntityManager em;

    /** 탈퇴한 회원의 원본을 지울 때 양쪽 화면에 쓰였던 사본도 같은 트랜잭션에서 제거한다. */
    @EventListener
    public void erase(MemberErasure event) {
        List<?> rows = em.createNativeQuery("""
                select id from match_case where owner_id=:id or instructor_id=:id order by id for update
                """, UUID.class).setParameter("id", event.member()).getResultList();
        var ids = rows.stream().map(UUID.class::cast).toList();
        if (ids.isEmpty()) return;
        em.createNativeQuery("update interview set venue=null where case_id in (:ids) and venue is not null")
                .setParameter("ids", ids).executeUpdate();
        em.createNativeQuery("update match_round set snapshot='{\"erased\":true}' where case_id in (:ids)")
                .setParameter("ids", ids).executeUpdate();
        em.createNativeQuery("""
                update progress_event set details=details - 'change' - 'message' - 'recipients' - 'grounds'
                    #- '{report,reason}' where case_id in (:ids)
                """).setParameter("ids", ids).executeUpdate();
    }

    /** 매칭을 만들기 전 특정 공고에만 붙어 있던 운영 메모와 안내도 삭제한다. */
    @EventListener
    public void erase(JobsErased event) {
        em.createNativeQuery("""
                update progress_event set details=details - 'message' - 'recipients'
                where job_request_id in (:ids) and event_type in ('INTERNAL_MEMO','OPERATOR_NOTICE')
                """).setParameter("ids", event.jobs()).executeUpdate();
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> lockDisclosures(Instant before) {
        List<?> rows = em.createNativeQuery("""
                select m.id from match_case m where m.close_reason='HIRED' and m.hiring_confirmed_at<=:before
                and exists (select 1 from disclosure_consent c where c.case_id=m.id and c.ended_at is null)
                order by m.id limit 100 for update skip locked
                """, UUID.class).setParameter("before", before).getResultList();
        return rows.stream().map(UUID.class::cast).toList();
    }

    /** 재추천 전 묶음의 원문은 현재 진행 상태와 무관하게 해당 묶음의 종료 시각으로 지운다. */
    @Override
    public int eraseConditions(Instant before, Instant hiredBefore) {
        int venues = em.createNativeQuery("""
                update interview set venue=null where case_id in (
                    select m.id from match_case m join interview i on i.case_id=m.id
                    where i.venue is not null and m.state='CLOSED'
                      and (m.close_reason<>'HIRED' or m.hiring_confirmed_at<=:hiredBefore)
                    order by m.id limit 100 for update of m skip locked)
                """).setParameter("hiredBefore", hiredBefore).executeUpdate();
        int snapshots = em.createNativeQuery("""
                update match_round set snapshot='{"erased":true}' where id in (
                    select r.id from match_round r join match_case m on m.id=r.case_id
                    where coalesce(r.archived_at,m.closed_at)<=:before and r.snapshot<>'{"erased":true}'::jsonb
                    order by m.id, r.id limit 100 for update of m skip locked)
                """).setParameter("before", before).executeUpdate();
        // 진행 이력에는 재추천 이전의 변경 전후 값과 원장이 쓴 채용 사유도 포함된다.
        int details = em.createNativeQuery("""
                update progress_event set details=details - 'change' - 'message' - 'recipients' - 'grounds'
                    #- '{report,reason}' where id in (
                    select e.id from progress_event e join match_case m on m.id=e.case_id
                    where %s
                      and (jsonb_exists_any(e.details,array['change','message','grounds'])
                           or e.details #> '{report,reason}' is not null)
                    order by m.id, e.id limit 100 for update of m skip locked)
                """.formatted(ProgressPrivacy.EXPIRED)).setParameter("before", before).executeUpdate();
        return venues + snapshots + details;
    }

    /** {@inheritDoc} */
    @Override
    public List<Ended> lockEnded(Instant before, UUID after, int limit) {
        String cursor = after == null ? "" : " and m.id>:after";
        var query = em.createNativeQuery("""
                select m.id, m.job_request_id, coalesce(m.closed_at<=:before,false) from match_case m
                where ((m.state='CLOSED' and m.closed_at<=:before and not exists
                           (select 1 from disclosure_consent c where c.case_id=m.id and c.ended_at is null))
                    or (coalesce(m.closed_at>:before,true) and exists
                           (select 1 from match_round r where r.case_id=m.id and r.archived_at<=:before)))
                """ + cursor + " order by m.id limit :limit for update skip locked", Ended.class)
                .setParameter("before", before).setParameter("limit", limit);
        if (after != null) query.setParameter("after", after);
        List<?> rows = query.getResultList();
        return rows.stream().map(Ended.class::cast).toList();
    }

    /** 같은 매칭의 현재 일정·연락처와 새 회차를 잘못 지우지 않도록 회차 번호로 이력을 한정한다. */
    @Override
    public int clearArchived(List<UUID> cases, Instant before) {
        int events = em.createNativeQuery("""
                delete from progress_event e where e.case_id in (:ids) and exists (
                    select 1 from match_round r where r.case_id=e.case_id and r.archived_at<=:before
                        and e.details->>'roundId'=cast(r.id as text))
                """).setParameter("ids", cases).setParameter("before", before).executeUpdate();
        return events + em.createNativeQuery("delete from match_round where case_id in (:ids) and archived_at<=:before")
                .setParameter("ids", cases).setParameter("before", before).executeUpdate();
    }

    /** 일정과 선택 후보의 양방향 참조를 먼저 푼다. 재개 가능한 공고에는 매칭 번호와 마지막 회차만 남긴다. */
    @Override
    public int clearHistory(List<UUID> cases, List<UUID> retired) {
        int changed = remove("progress_event", cases);
        changed += remove("disclosure_consent", cases);
        changed += em.createNativeQuery("""
                update interview set state='CLOSED', venue=null, selected_slot_id=null, instructor_confirmed_at=null,
                    owner_confirmed_at=null, first_confirmed_at=null, held_status=null, not_held_reason=null,
                    held_recorded_by=null, held_recorded_at=null
                where case_id in (:ids) and (selected_slot_id is not null or first_confirmed_at is not null
                    or held_status is not null or venue is not null)
                """).setParameter("ids", cases).executeUpdate();
        changed += remove("interview_slot", cases);
        changed += em.createNativeQuery("""
                delete from match_round r where case_id in (:ids) and exists (
                    select 1 from match_round n where n.case_id=r.case_id and n.round_no>r.round_no)
                """).setParameter("ids", cases).executeUpdate();
        // 30일 정리와 실행 순서가 바뀌어도 마지막 회차에는 조건 원문과 양측 의사가 남지 않는다.
        changed += em.createNativeQuery("""
                update match_round set snapshot='{"erased":true}', owner_intent=null, owner_intent_at=null,
                    instructor_intent=null, instructor_intent_at=null
                where case_id in (:ids) and (snapshot<>'{"erased":true}'::jsonb
                    or owner_intent is not null or instructor_intent is not null)
                """).setParameter("ids", cases).executeUpdate();
        if (retired.isEmpty()) return changed;
        changed += remove("interview", retired);
        changed += remove("match_round", retired);
        return changed + em.createNativeQuery("delete from match_case where id in (:ids)")
                .setParameter("ids", retired).executeUpdate();
    }

    /** 이 클래스에서 지정한 매칭 하위 테이블만 대상으로 한다. */
    private int remove(String table, List<UUID> ids) {
        return em.createNativeQuery("delete from " + table + " where case_id in (:ids)")
                .setParameter("ids", ids).executeUpdate();
    }
}
