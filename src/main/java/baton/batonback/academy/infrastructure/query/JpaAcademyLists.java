package baton.batonback.academy.infrastructure.query;

import baton.batonback.academy.api.PendingVerifications;
import baton.batonback.academy.application.query.AcademyLists;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.shared.Slice;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 각 목록에서 화면에 필요한 칸만 읽는다. */
@Repository
@RequiredArgsConstructor
class JpaAcademyLists implements AcademyLists, PendingVerifications {

    private final EntityManager em;

    /** 원장 본인만 보는 학원 전환 목록이다. */
    @Override
    public Slice<Summary> owned(UUID owner, UUID cursor, int size) {
        var query = em.createQuery("""
                select a.id, a.alias, a.name, a.verificationStatus, a.rowVersion from AcademyJpaEntity a
                where a.ownerId = :owner
                """ + (cursor == null ? "" : " and a.id > :cursor") + " order by a.id", Summary.class)
                .setParameter("owner", owner);
        if (cursor != null) {
            query.setParameter("cursor", cursor);
        }
        return Slice.from(query.setMaxResults(Slice.limit(size)).getResultList(), size, Summary::id);
    }

    /** 대기열에서 빠져도 검수 건의 신청 시각은 그대로이므로 그 시각부터 이어 읽는다. */
    @Override
    public Slice<Ticket> queue(ReviewStatus status, UUID cursor, int size) {
        String after = cursor == null ? "" : """
                and (v.submittedAt, v.id) > (select p.submittedAt, p.id from VerificationJpaEntity p
                    where p.id = :cursor and p.kind = 'ACADEMY')
                """;
        var query = em.createQuery("""
                select v.id, v.verificationType, v.roundNo, v.submittedAt, v.status, v.rowVersion
                from VerificationJpaEntity v
                where v.kind = 'ACADEMY' and v.erasedAt is null and v.status = :status
                """ + after + " order by v.submittedAt, v.id", Ticket.class).setParameter("status", status);
        if (cursor != null) {
            query.setParameter("cursor", cursor);
        }
        return Slice.from(query.setMaxResults(Slice.limit(size)).getResultList(), size, Ticket::id);
    }

    /** 다른 학원의 번호를 커서로 넣어도 과거 제출 내역을 조회할 수 없다. */
    @Override
    public Slice<Outcome> history(UUID academy, UUID cursor, int size) {
        String before = cursor == null ? "" : """
                and (v.submittedAt, v.id) < (select p.submittedAt, p.id from VerificationJpaEntity p
                    where p.id = :cursor and p.academyId = :academy)
                """;
        var query = em.createQuery("""
                select v.id, v.verificationType, v.roundNo, v.submittedAt, v.status, v.reason
                from VerificationJpaEntity v
                where v.academyId = :academy and v.erasedAt is null
                """ + before + " order by v.submittedAt desc, v.id desc", Outcome.class)
                .setParameter("academy", academy);
        if (cursor != null) {
            query.setParameter("cursor", cursor);
        }
        return Slice.from(query.setMaxResults(Slice.limit(size)).getResultList(), size, Outcome::id);
    }

    /** 신청자와 제출 서류를 제외한 학원 검수 대기열을 조회한다. */
    @Override
    public List<Verification> pendingVerifications(UUID after, int limit) {
        String cursor = after == null ? "" : " and v.id > :after";
        var query = em.createQuery("""
                select v.id, v.submittedAt from VerificationJpaEntity v
                where v.kind = 'ACADEMY' and v.erasedAt is null and v.status = PENDING
                """ + cursor + " order by v.id", Verification.class).setMaxResults(limit);
        if (after != null) query.setParameter("after", after);
        return query.getResultList();
    }
}
