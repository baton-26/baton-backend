package baton.batonback.safety.infrastructure.persistence;

import baton.batonback.safety.api.OpenReports;
import baton.batonback.safety.domain.AbuseReport;
import baton.batonback.safety.domain.ReportRepository;
import baton.batonback.safety.domain.Review;
import baton.batonback.safety.domain.Reviews;
import baton.batonback.safety.domain.Sanction;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 같은 요청에 대한 응답과 연도별 번호가 여러 서버에서도 겹치지 않게 한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaReports implements ReportRepository, Reviews, OpenReports {

    /** 모든 잠금과 INSERT가 하나의 트랜잭션을 사용한다. */
    private final EntityManager em;

    /** 첫 행이 없는 경우에도 같은 신고자의 같은 요청 키는 한 번에 하나만 처리한다. */
    @Override
    public Optional<AbuseReport> previous(UUID reporter, UUID requestId) {
        em.createNativeQuery("select pg_advisory_xact_lock(hashtext('report.request'), hashtext(:key))")
                .setParameter("key", reporter + ":" + requestId).getSingleResult();
        return Optional.ofNullable(em.createQuery("""
                select r from ReportJpaEntity r where r.reporterId=:reporter and r.requestId=:request
                """, ReportJpaEntity.class).setParameter("reporter", reporter).setParameter("request", requestId)
                .getSingleResultOrNull()).map(this::read);
    }

    /** 저장된 스냅샷과 입력을 복원하고 처리 상태에는 영향을 주지 않는다. */
    private AbuseReport read(ReportJpaEntity row) {
        var submission = new AbuseReport.Submission(row.requestId, row.targetCaseId, row.targetRoundId,
                row.category, row.reportType, row.reason);
        return new AbuseReport(row.id, row.reportNo, row.reporterId, submission,
                row.targetAccountId, row.targetJobId, row.reportedSnapshot, row.createdAt);
    }

    /** 마지막 순번을 문자열로 비교하면 9999 다음의 값이 잘못되므로 숫자 인덱스를 사용한다. */
    @Override
    public String nextNumber(int year) {
        em.createNativeQuery("select pg_advisory_xact_lock(hashtext('report.year'), :year)")
                .setParameter("year", year).getSingleResult();
        var sequence = em.createNativeQuery("""
                select coalesce(max(cast(substring(report_no from 6) as bigint)),0)+1
                from abuse_report where left(report_no,4)=:year
                """, Long.class).setParameter("year", Integer.toString(year)).getSingleResult();
        return String.format(Locale.ROOT, "%04d-%04d", year, sequence);
    }

    /** 공개 사본과 처리 정보는 같은 신고 행의 버전에서 복원한다. */
    private Review review(ReportJpaEntity row) {
        if (row == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var decision = row.actionLevel == null ? null : new Review.Decision(Review.Action.valueOf(row.actionLevel),
                row.resolution, row.reporterReply, row.internalNote);
        return new Review(read(row), Review.Status.valueOf(row.status), row.rowVersion,
                row.handledBy, decision, row.resolvedAt);
    }

    /** 상세 조회는 잠그지 않고, 결정과 조기 해제는 같은 신고를 먼저 잠근다. */
    @Override
    public Review get(UUID id, boolean lock) {
        return review(em.find(ReportJpaEntity.class, id, lock ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE));
    }

    /** 신고자와 접수 번호를 동시에 검사한다. */
    @Override
    public Review own(UUID member, String number) {
        return review(em.createQuery("""
                select r from ReportJpaEntity r where r.reporterId=:member and r.reportNo=:number
                """, ReportJpaEntity.class).setParameter("member", member).setParameter("number", number)
                .getSingleResultOrNull());
    }

    /** 처리 상태가 바뀌어도 최초 접수 시각과 ID로 목록을 이어 읽는다. */
    @Override
    public List<Summary> list(Review.Status status, UUID cursor, int limit) {
        String after = cursor == null ? "" : """
                and exists (select k.id from ReportJpaEntity k where k.id=:cursor
                    and (r.createdAt > k.createdAt or r.createdAt=k.createdAt and r.id>k.id))
                """;
        var query = em.createQuery("""
                select r.id, concat('RPT-',r.reportNo), r.category, r.reportType, r.status, r.rowVersion, r.createdAt
                from ReportJpaEntity r where r.status=:status
                """ + after + " order by r.createdAt,r.id", Summary.class)
                .setParameter("status", status.name()).setMaxResults(limit);
        if (cursor != null) query.setParameter("cursor", cursor);
        return query.getResultList();
    }

    /** 검토 결과를 반영하고 낙관적 버전 충돌을 제재 전에 검사한다. */
    @Override
    public void update(Review review) {
        var row = em.find(ReportJpaEntity.class, review.report().id());
        row.handledBy = review.handler();
        row.status = review.status().name();
        var decision = review.decision();
        if (decision != null) {
            row.actionLevel = decision.action().name();
            row.resolution = decision.resolution();
            row.reporterReply = decision.reporterReply();
            row.internalNote = decision.internalNote();
            row.resolvedAt = review.resolvedAt();
        }
        em.flush();
    }

    /** 한 신고의 제재는 최대 한 건이다. */
    @Override
    public Optional<Sanction> sanction(UUID report) {
        var row = em.createQuery("select s from SanctionJpaEntity s where s.reportId=:report", SanctionJpaEntity.class)
                .setParameter("report", report).getSingleResultOrNull();
        if (row == null) return Optional.empty();
        return Optional.of(new Sanction(row.id, row.accountId, row.reportId, row.decidedBy, row.kind, row.reason,
                row.startsAt, row.endsAt, row.revokedAt, row.revokedBy, row.revokeReason));
    }

    /** 경고와 정지에만 별도 제재 기록을 만든다. */
    @Override
    public void impose(Sanction sanction) {
        var row = new SanctionJpaEntity();
        row.id = sanction.id();
        row.accountId = sanction.member();
        row.reportId = sanction.report();
        row.decidedBy = sanction.operator();
        row.kind = sanction.kind();
        row.reason = sanction.grounds();
        row.startsAt = sanction.start();
        row.endsAt = sanction.end();
        em.persist(row);
    }

    /** 다른 정지의 효력을 재검사하기 전에 해제를 DB에 반영한다. */
    @Override
    public void release(Sanction sanction) {
        var row = em.find(SanctionJpaEntity.class, sanction.id());
        row.revokedAt = sanction.revokedAt();
        row.revokedBy = sanction.revokedBy();
        row.revokeReason = sanction.revokeReason();
        em.flush();
    }

    /** 제출한 뒤에는 원본을 수정하지 않는다. */
    @Override
    public void insert(AbuseReport report) {
        var input = report.submission();
        var row = new ReportJpaEntity();
        row.id = report.id();
        row.reportNo = report.number();
        row.reporterId = report.reporter();
        row.requestId = input.requestId();
        row.targetCaseId = input.caseId();
        row.targetRoundId = input.roundId();
        row.targetAccountId = report.targetAccount();
        row.targetJobId = report.targetJob();
        row.category = input.category();
        row.reportType = input.type();
        row.status = "NEW";
        row.reason = input.reason();
        row.reportedSnapshot = report.snapshot();
        row.createdAt = report.createdAt();
        em.persist(row);
    }

    /** 접수와 검토 단계의 신고 번호와 접수 시각을 조회한다. */
    @Override
    public List<Report> openReports(UUID after, int limit) {
        String cursor = after == null ? "" : " and r.id > :after";
        var query = em.createQuery("""
                select r.id, concat('RPT-', r.reportNo), r.createdAt from ReportJpaEntity r
                where r.status in ('NEW', 'REVIEWING')
                """ + cursor + " order by r.id", Report.class).setMaxResults(limit);
        if (after != null) query.setParameter("after", after);
        return query.getResultList();
    }
}
