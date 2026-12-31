package baton.batonback.matching.infrastructure;

/** 매칭 이력의 조회와 원문 파기에 동일한 종료 시각을 적용하는 PostgreSQL 조건이다. */
public final class ProgressPrivacy {

    /** 매칭(m)이 다시 열렸어도 종료된 옛 회차 시점까지의 이력(e)은 계속 보호한다. */
    public static final String EXPIRED = """
            (coalesce(m.closed_at <= :before, false) or exists (
                select 1 from match_round r where r.case_id=m.id
                    and r.archived_at <= :before and e.occurred_at <= r.archived_at))
            """;

    /** 고정된 조건만 공유한다. */
    private ProgressPrivacy() {}
}
