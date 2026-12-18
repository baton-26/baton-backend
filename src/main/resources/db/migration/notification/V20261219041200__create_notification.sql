-- 매칭, 구인, 신고의 외래 키는 각 대상 표를 도입하는 마이그레이션에서 연결한다.
CREATE TABLE notification (
    id UUID PRIMARY KEY,
    recipient_id UUID NOT NULL REFERENCES account (id),
    event_key TEXT NOT NULL,
    kind TEXT NOT NULL,
    case_id UUID,
    job_request_id UUID,
    verification_id UUID REFERENCES verification_case (id),
    report_id UUID,
    created_at TIMESTAMPTZ NOT NULL,
    read_at TIMESTAMPTZ,
    UNIQUE (event_key, recipient_id),
    CHECK (num_nonnulls(case_id, job_request_id, verification_id, report_id) <= 1),
    CHECK (kind <> 'VERIFICATION_RESULT' OR verification_id IS NOT NULL)
);

CREATE INDEX notification_inbox ON notification (recipient_id, created_at DESC, id);

CREATE TABLE notification_delivery (
    id UUID PRIMARY KEY,
    notification_id UUID NOT NULL REFERENCES notification (id),
    channel TEXT NOT NULL CHECK (channel IN ('EMAIL', 'PUSH')),
    delivery_state TEXT NOT NULL CHECK (delivery_state IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    next_attempt_at TIMESTAMPTZ,
    lease_until TIMESTAMPTZ,
    provider_message_id TEXT,
    last_error_code TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    sent_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (notification_id, channel)
);

CREATE INDEX notification_ready ON notification_delivery (next_attempt_at, id) WHERE delivery_state = 'PENDING';
