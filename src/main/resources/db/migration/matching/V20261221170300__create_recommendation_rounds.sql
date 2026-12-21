-- 이전 회차의 대조 결과와 양쪽 응답은 재추천 이후에도 보존한다.
CREATE TABLE match_round (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES match_case (id),
    round_no INTEGER NOT NULL CHECK (round_no >= 1),
    kind TEXT NOT NULL CHECK (kind IN ('RECOMMEND', 'RECONFIRM')),
    changed_side TEXT CHECK (changed_side IN ('OWNER', 'INSTRUCTOR')),
    sent_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > sent_at),
    owner_intent TEXT CHECK (owner_intent IN ('WANT', 'DECLINE')),
    owner_intent_at TIMESTAMPTZ,
    instructor_intent TEXT CHECK (instructor_intent IN ('WANT', 'DECLINE')),
    instructor_intent_at TIMESTAMPTZ,
    job_version INTEGER NOT NULL CHECK (job_version >= 1),
    instructor_version INTEGER NOT NULL CHECK (instructor_version >= 1),
    snapshot JSONB NOT NULL CHECK (jsonb_typeof(snapshot) = 'object'),
    match_grade TEXT NOT NULL CHECK (match_grade IN ('EXACT', 'PAY_NEAR', 'CHECK_NEEDED')),
    outcome TEXT CHECK (outcome IN ('MATCHED', 'NOT_MATCHED', 'CONDITION_ENDED', 'REPLACED')),
    closed_at TIMESTAMPTZ,
    UNIQUE (case_id, round_no),
    CHECK ((kind = 'RECONFIRM') = (changed_side IS NOT NULL)),
    CHECK ((owner_intent IS NULL) = (owner_intent_at IS NULL)),
    CHECK ((instructor_intent IS NULL) = (instructor_intent_at IS NULL)),
    CHECK ((outcome IS NULL) = (closed_at IS NULL))
);
CREATE UNIQUE INDEX match_round_open ON match_round (case_id) WHERE closed_at IS NULL;
CREATE INDEX match_round_due ON match_round (expires_at, id) WHERE closed_at IS NULL;

CREATE TABLE progress_event (
    id UUID PRIMARY KEY,
    case_id UUID REFERENCES match_case (id),
    job_request_id UUID REFERENCES job_request (id),
    actor_id UUID REFERENCES account (id),
    event_type TEXT NOT NULL,
    visibility TEXT NOT NULL CHECK (visibility IN ('PARTIES', 'OPERATOR_ONLY')),
    occurred_at TIMESTAMPTZ NOT NULL,
    details JSONB NOT NULL CHECK (jsonb_typeof(details) = 'object'),
    CHECK (num_nonnulls(case_id, job_request_id) = 1),
    CHECK (event_type <> 'EXCLUDED_AUTO_CLOSED' OR visibility = 'OPERATOR_ONLY')
);
CREATE INDEX progress_by_case ON progress_event (case_id, occurred_at, id);
ALTER TABLE notification ADD CONSTRAINT notification_match_required CHECK (kind <> 'NEW_MATCH' OR case_id IS NOT NULL);
