-- 공고와 매칭에 같은 요청을 중복 적용하지 않는다. 기존 사건에는 요청 키가 없다.
CREATE UNIQUE INDEX operator_note_request ON progress_event (actor_id, (details->>'requestId'))
    WHERE event_type IN ('OPERATOR_NOTICE', 'INTERNAL_MEMO');

-- 매칭은 이미 progress_by_case가 있다. 공고 이력만 별도로 조회한다.
CREATE INDEX progress_by_job ON progress_event (job_request_id, occurred_at, id)
    WHERE job_request_id IS NOT NULL;
