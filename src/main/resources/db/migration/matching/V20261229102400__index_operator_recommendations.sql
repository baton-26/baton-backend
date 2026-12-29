-- 같은 운영자의 동일한 전송 요청은 공고와 회차에 걸쳐 한 번만 반영한다.
CREATE UNIQUE INDEX operator_recommendation_request ON progress_event (actor_id, (details->>'requestId'))
    WHERE event_type = 'OPERATOR_RECOMMENDED';
