-- 대상 원문은 저장하지 않는다. 대상이 삭제돼도 당시 식별자를 남긴다.
CREATE TABLE audit_event (
    id          UUID PRIMARY KEY,
    actor_id    UUID REFERENCES account (id),
    target_type TEXT NOT NULL,
    target_id   UUID NOT NULL,
    action      TEXT NOT NULL,
    purpose     TEXT NOT NULL,
    result      TEXT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT audit_event_result_check CHECK (result IN ('SUCCESS', 'DENIED'))
);

CREATE INDEX audit_event_actor_time ON audit_event (actor_id, occurred_at DESC);
CREATE INDEX audit_event_target_time ON audit_event (target_type, target_id, occurred_at DESC);
