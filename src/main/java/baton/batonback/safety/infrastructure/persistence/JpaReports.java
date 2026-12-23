package baton.batonback.safety.infrastructure.persistence;

import baton.batonback.safety.domain.AbuseReport;
import baton.batonback.safety.domain.ReportRepository;
import jakarta.persistence.EntityManager;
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
class JpaReports implements ReportRepository {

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
}
