-- closed_at은 추천 응답 종료 시각이다. 재추천으로 덮어쓰게 되는 매칭 종료 시각을 별도로 보존한다.
ALTER TABLE match_round ADD COLUMN archived_at TIMESTAMPTZ;

-- 과거 재추천은 당시에 남은 취소·미진행 이력을 우선한다. 종료 근거가 없는 예전 회차는
-- 마지막으로 확인할 수 있는 해당 회차의 종료 시각까지만 인정해 새 회차가 기한을 연장하지 않게 한다.
WITH previous AS (
    SELECT r.id, r.case_id, r.sent_at, r.closed_at,
           min(r.sent_at) FILTER (WHERE r.kind = 'RECOMMEND') OVER (
               PARTITION BY r.case_id ORDER BY r.round_no
               ROWS BETWEEN 1 FOLLOWING AND UNBOUNDED FOLLOWING
           ) AS next_start
    FROM match_round r
)
UPDATE match_round r SET archived_at = coalesce((
    SELECT max(e.occurred_at) FROM progress_event e
    WHERE e.case_id = p.case_id AND e.occurred_at >= p.sent_at AND e.occurred_at <= p.next_start
      AND (e.event_type IN ('INTERVIEW_CANCELLED', 'INTERVIEW_CONDITION_CANCELLED', 'EXCLUDED_AUTO_CLOSED')
           OR (e.event_type = 'INTERVIEW_ATTENDANCE' AND e.details->>'next' = 'CLOSE'))
), p.closed_at, p.sent_at)
FROM previous p WHERE r.id = p.id AND p.next_start IS NOT NULL;

CREATE INDEX match_round_archived_retention_idx ON match_round (archived_at, case_id)
    WHERE archived_at IS NOT NULL AND snapshot <> '{"erased":true}'::jsonb;
CREATE INDEX match_case_closed_retention_idx ON match_case (closed_at, id) WHERE closed_at IS NOT NULL;
