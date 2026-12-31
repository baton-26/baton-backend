package baton.batonback.safety.infrastructure.persistence;

import baton.batonback.safety.application.port.ReportCleanup;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 신고 검토와 파기가 같은 행의 잠금을 사용하도록 한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaReportCleanup implements ReportCleanup {

    private final EntityManager em;

    /** 진행 중인 신고는 별도 증빙으로 유지하고, 정지 해제 사유에는 해제 시점부터 기한을 적용한다. */
    @Override
    public int eraseContent(Instant before, Instant now) {
        List<?> rows = em.createNativeQuery("""
                select id from abuse_report where status='RESOLVED' and resolved_at <= :before and erased_at is null
                order by resolved_at, id limit 100 for update skip locked
                """, UUID.class).setParameter("before", before).getResultList();
        if (!rows.isEmpty()) {
            var ids = rows.stream().map(UUID.class::cast).toList();
            em.createNativeQuery("""
                    update abuse_report set reason='파기됨', reported_snapshot='{"erased":true}', resolution='파기됨',
                        reporter_reply='파기됨', internal_note=null, row_version=row_version+1, erased_at=:now
                    where id in (:ids)
                    """).setParameter("ids", ids).setParameter("now", now).executeUpdate();
            em.createNativeQuery("update account_sanction set reason='파기됨' where report_id in (:ids)")
                    .setParameter("ids", ids).executeUpdate();
        }
        int revocations = em.createNativeQuery("""
                update account_sanction set revoke_reason='파기됨' where id in (
                    select id from account_sanction where report_id is not null and revoked_at <= :before
                    and revoke_reason <> '파기됨' order by id limit 100 for update skip locked)
                """).setParameter("before", before).executeUpdate();
        return rows.size() + revocations;
    }

    /** 해제 또는 만료되지 않은 정지와 효력 종료 후 90일이 지나지 않은 정지는 계속 보호한다. */
    @Override
    public List<UUID> lockExpired(Instant before) {
        List<?> rows = em.createNativeQuery("""
                select r.id from abuse_report r where r.status='RESOLVED' and r.resolved_at <= :before
                and not exists (select 1 from account_sanction s where s.report_id=r.id and s.kind='SUSPENSION'
                    and coalesce(s.revoked_at, s.ends_at, 'infinity'::timestamptz) > :before)
                order by r.resolved_at, r.id limit 100 for update skip locked
                """, UUID.class).setParameter("before", before).getResultList();
        return rows.stream().map(UUID.class::cast).toList();
    }

    /** {@inheritDoc} */
    @Override
    public void delete(List<UUID> ids) {
        em.createNativeQuery("delete from account_sanction where report_id in (:ids)")
                .setParameter("ids", ids).executeUpdate();
        em.createNativeQuery("delete from abuse_report where id in (:ids)")
                .setParameter("ids", ids).executeUpdate();
    }

    /** {@inheritDoc} */
    @Override
    public Set<UUID> retainedCases(List<UUID> cases) {
        return Set.copyOf(em.createQuery("""
                select distinct r.targetCaseId from ReportJpaEntity r where r.targetCaseId in :cases
                """, UUID.class).setParameter("cases", cases).getResultList());
    }
}
