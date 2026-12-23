package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.safety.api.ReportHistory;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 처리자가 별도 계정을 지정하지 못하도록 신고 대상과 원래 매칭을 다시 대조한다. */
@Repository
@RequiredArgsConstructor
class JpaReportHistory implements ReportHistory {

    private final InterviewViews views;
    private final EntityManager em;

    /** 공고 신고는 매칭 당시 원장, 프로필과 행위 신고는 원래 상대에게만 적용한다. */
    @Override
    public UUID subject(UUID caseId, UUID reporter, UUID targetJob, UUID targetAccount) {
        var pair = views.parties(caseId).orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));
        if (pair.instructor().equals(reporter)
                && (pair.job().equals(targetJob) || pair.owner().equals(targetAccount))) return pair.owner();
        if (pair.owner().equals(reporter) && pair.instructor().equals(targetAccount)) return pair.instructor();
        throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
    }

    /** 사건 상세 JSON과 상대 개인정보는 쿼리에서부터 빼고 조회한다. */
    @Override
    public List<Entry> events(UUID id) {
        List<?> rows = em.createNativeQuery("""
                select event_type, occurred_at from progress_event where case_id=:id order by occurred_at,id
                """).setParameter("id", id).getResultList();
        return rows.stream().map(Object[].class::cast).map(row -> new Entry((String) row[0], (Instant) row[1])).toList();
    }
}
