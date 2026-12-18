CREATE TABLE verification_case (
    id UUID PRIMARY KEY,
    academy_id UUID REFERENCES academy (id),
    instructor_id UUID,
    kind TEXT NOT NULL,
    root_case_id UUID NOT NULL REFERENCES verification_case (id),
    round_no INTEGER NOT NULL CHECK (round_no >= 1),
    subject_version INTEGER NOT NULL CHECK (subject_version >= 1),
    submitted_snapshot JSONB NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'SUPPLEMENT_REQUESTED', 'REJECTED')),
    check_basic_info BOOLEAN NOT NULL DEFAULT false,
    check_business BOOLEAN NOT NULL DEFAULT false,
    check_authority BOOLEAN NOT NULL DEFAULT false,
    subject_agreed_at TIMESTAMPTZ,
    notice_version TEXT,
    submitted_at TIMESTAMPTZ NOT NULL,
    reviewed_by UUID REFERENCES account (id),
    reviewed_at TIMESTAMPTZ,
    reason TEXT,
    internal_note TEXT,
    row_version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (root_case_id, round_no),
    CHECK ((round_no = 1) = (root_case_id = id)),
    -- 강사 프로필을 만드는 단계에서 instructor_id 외래 키를 연결한다.
    CHECK ((kind = 'ACADEMY' AND academy_id IS NOT NULL AND instructor_id IS NULL)
        OR (kind = 'INSTRUCTOR' AND academy_id IS NULL AND instructor_id IS NOT NULL)),
    CHECK (kind <> 'ACADEMY' OR status <> 'APPROVED' OR (check_basic_info AND check_business AND check_authority)),
    CHECK ((status = 'PENDING' AND reviewed_at IS NULL AND reviewed_by IS NULL)
        OR (status <> 'PENDING' AND reviewed_at IS NOT NULL AND reviewed_by IS NOT NULL
            AND reason IS NOT NULL AND btrim(reason) <> ''))
);

CREATE UNIQUE INDEX verification_one_pending ON verification_case (academy_id) WHERE status = 'PENDING';
CREATE INDEX verification_history ON verification_case (academy_id, submitted_at, id);
CREATE INDEX verification_queue ON verification_case (kind, status, submitted_at, id);
