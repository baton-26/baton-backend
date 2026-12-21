-- 한 공고와 한 강사는 재추천되어도 같은 매칭과 익명 번호를 쓴다.
CREATE TABLE match_case (
    id UUID PRIMARY KEY,
    job_request_id UUID NOT NULL REFERENCES job_request (id),
    instructor_id UUID NOT NULL REFERENCES instructor_profile (account_id),
    owner_id UUID NOT NULL REFERENCES account (id),
    match_no INTEGER NOT NULL UNIQUE CHECK (match_no BETWEEN 100000 AND 999999),
    source TEXT NOT NULL CHECK (source IN ('SERVER', 'OPERATOR')),
    created_by UUID REFERENCES account (id),
    state TEXT NOT NULL CHECK (state IN ('RESPONDING', 'INTERVIEWING', 'CLOSED')),
    created_at TIMESTAMPTZ NOT NULL,
    close_reason TEXT CHECK (close_reason IN ('NOT_MATCHED', 'CONDITION_CHANGED', 'INTERVIEW_CANCELLED',
        'INTERVIEW_NOT_HELD', 'HIRED', 'NOT_HIRED', 'RESTRICTED')),
    closed_at TIMESTAMPTZ,
    hiring_outcome TEXT CHECK (hiring_outcome IN ('HIRED', 'NOT_HIRED', 'UNDECIDED', 'UNDER_REVIEW')),
    result_reported_by UUID REFERENCES account (id),
    result_reported_at TIMESTAMPTZ,
    hiring_confirm_due_at TIMESTAMPTZ,
    hiring_confirmed_at TIMESTAMPTZ,
    hiring_disputed_at TIMESTAMPTZ,
    hiring_dispute_reviewed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (job_request_id, instructor_id),
    CHECK (owner_id <> instructor_id),
    CHECK ((source = 'OPERATOR') = (created_by IS NOT NULL)),
    CHECK ((state = 'CLOSED') = (closed_at IS NOT NULL)),
    CHECK ((state = 'CLOSED') = (close_reason IS NOT NULL))
);
CREATE INDEX match_case_instructor ON match_case (instructor_id, state);
CREATE INDEX match_case_owner ON match_case (owner_id, state);
ALTER TABLE notification ADD CONSTRAINT notification_case_fk FOREIGN KEY (case_id) REFERENCES match_case (id);
