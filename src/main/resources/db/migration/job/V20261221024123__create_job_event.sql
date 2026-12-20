-- 모집 중인 공고의 상태와 공개 설정이 실제로 바뀐 시점만 기록한다.
CREATE TABLE job_event (
    id UUID PRIMARY KEY,
    job_request_id UUID NOT NULL REFERENCES job_request (id),
    actor_id UUID REFERENCES account (id),
    event_type TEXT NOT NULL CHECK (event_type IN
        ('OPENED', 'PAUSED', 'RESUMED', 'CLOSED', 'BOARD_ON', 'BOARD_OFF', 'AUTO_PAUSED', 'CONDITION_CHANGED')),
    condition_version INTEGER NOT NULL CHECK (condition_version >= 1),
    changes JSONB,
    occurred_at TIMESTAMPTZ NOT NULL,
    CHECK ((event_type = 'AUTO_PAUSED') = (actor_id IS NULL)),
    CHECK (changes IS NULL OR (event_type = 'CONDITION_CHANGED' AND jsonb_typeof(changes) = 'object'))
);

CREATE INDEX job_event_history ON job_event (job_request_id, occurred_at, id);
