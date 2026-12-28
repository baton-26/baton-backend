package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.application.query.OperatorNoticeViews;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 회원에게는 사건 종류와 공개 범위가 모두 맞는 안내 본문만 투영한다. */
@Repository
@RequiredArgsConstructor
class JpaOperatorNoticeViews implements OperatorNoticeViews {

    private final EntityManager em;

    /** 다른 대상이나 내부 메모의 식별자를 커서로 사용해도 그 시각을 기준으로 삼지 않는다. */
    @Override
    public List<Notice> received(UUID member, Target target, UUID cursor, int limit) {
        String scope = target.caseId() == null ? "job_request_id" : "case_id";
        String after = cursor == null ? "" : """
                where (occurred_at, id) < (select occurred_at, id from visible where id=:cursor)
                """;
        String sql = """
                with visible as (
                    select id, job_request_id, case_id, details->>'message' as message, occurred_at
                    from progress_event where %s=:target and event_type='OPERATOR_NOTICE' and visibility='PARTIES'
                      and jsonb_exists(details->'recipients', :member)
                )
                select id, job_request_id, case_id, message, occurred_at from visible
                %s order by occurred_at desc, id desc
                """.formatted(scope, after);
        var query = em.createNativeQuery(sql, Notice.class).setParameter("target", target.id())
                .setParameter("member", member.toString());
        if (cursor != null) query.setParameter("cursor", cursor);
        List<?> rows = query.setMaxResults(limit).getResultList();
        return rows.stream().map(Notice.class::cast).toList();
    }
}
