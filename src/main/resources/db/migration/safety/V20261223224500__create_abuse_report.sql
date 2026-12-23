-- 매칭과 추천 회차가 별개의 정상 ID라도 서로 다른 매칭이면 접수하지 않는다.
ALTER TABLE match_round ADD CONSTRAINT match_round_case_pair UNIQUE (case_id, id);

CREATE TABLE abuse_report (
    id UUID PRIMARY KEY,
    reporter_id UUID NOT NULL REFERENCES account(id),
    request_id UUID NOT NULL,
    report_no TEXT NOT NULL UNIQUE CHECK (report_no ~ '^[0-9]{4}-[0-9]{4,}$'),
    category TEXT NOT NULL CHECK (category IN ('JOB_CONTENT', 'PROFILE_CONTENT', 'OTHER')),
    report_type TEXT NOT NULL CHECK (report_type IN ('FALSE_JOB', 'FALSE_PROFILE', 'NO_SHOW',
        'HARASSMENT', 'PRIVACY_MISUSE', 'SPAM_FRAUD', 'OTHER')),
    target_account_id UUID REFERENCES account(id),
    target_academy_id UUID REFERENCES academy(id),
    target_job_id UUID REFERENCES job_request(id),
    target_case_id UUID NOT NULL REFERENCES match_case(id),
    target_round_id UUID NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('NEW', 'REVIEWING', 'RESOLVED')),
    reason TEXT NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 2000),
    reported_snapshot JSONB NOT NULL CHECK (jsonb_typeof(reported_snapshot) = 'object'),
    handled_by UUID REFERENCES account(id),
    action_level TEXT CHECK (action_level IN ('NONE', 'NOTICE', 'WARNING', 'SUSPEND_7', 'SUSPEND_30', 'SUSPEND_INDEFINITE')),
    resolution TEXT,
    reporter_reply TEXT,
    internal_note TEXT,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    resolved_at TIMESTAMPTZ,
    UNIQUE (reporter_id, request_id),
    FOREIGN KEY (target_case_id, target_round_id) REFERENCES match_round(case_id, id),
    CHECK (num_nonnulls(target_account_id, target_academy_id, target_job_id) = 1),
    CHECK (target_account_id <> reporter_id),
    CHECK ((category = 'JOB_CONTENT') = (target_job_id IS NOT NULL)),
    CHECK (category <> 'PROFILE_CONTENT' OR target_account_id IS NOT NULL),
    CHECK ((status = 'NEW') = (handled_by IS NULL)),
    CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL)),
    CHECK ((status = 'RESOLVED') = (action_level IS NOT NULL)),
    CHECK (status <> 'RESOLVED' OR (resolution IS NOT NULL AND reporter_reply IS NOT NULL))
);
CREATE INDEX abuse_report_queue ON abuse_report(status, created_at, id);
CREATE INDEX abuse_report_annual ON abuse_report(left(report_no, 4), (substring(report_no from 6)::bigint));
ALTER TABLE notification ADD CONSTRAINT notification_report_fk FOREIGN KEY (report_id) REFERENCES abuse_report(id);
