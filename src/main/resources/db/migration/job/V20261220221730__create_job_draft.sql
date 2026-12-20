-- 인증 전 학원도 일부 조건만 담은 공고를 저장한다. 공고 번호는 삭제 후에도 재사용하지 않는다.
CREATE TABLE job_request (
    id UUID PRIMARY KEY,
    academy_id UUID NOT NULL REFERENCES academy (id),
    public_no INTEGER GENERATED ALWAYS AS IDENTITY UNIQUE,
    title TEXT CHECK (char_length(title) <= 60),
    work_region_id TEXT REFERENCES region (id),
    status TEXT NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'OPEN', 'PAUSED', 'CLOSED')),
    board_visible BOOLEAN NOT NULL DEFAULT false,
    headcount INTEGER CHECK (headcount > 0),
    work_type TEXT CHECK (work_type IN ('REGULAR', 'PART_TIME', 'SPECIAL', 'SUBSTITUTE')),
    other_subject_name TEXT CHECK (char_length(other_subject_name) <= 20),
    pay_unit TEXT CHECK (pay_unit IN ('HOURLY', 'MONTHLY', 'PER_LESSON')),
    pay_min BIGINT CHECK (pay_min > 0),
    pay_max BIGINT CHECK (pay_max > 0),
    term_type TEXT CHECK (term_type IN ('LONG', 'SHORT', 'NEGOTIABLE')),
    start_on DATE,
    start_negotiable BOOLEAN NOT NULL DEFAULT false,
    end_on DATE,
    closes_at TIMESTAMPTZ,
    min_career_months INTEGER CHECK (min_career_months >= 0),
    extra_duties TEXT[] NOT NULL DEFAULT '{}',
    duty_note TEXT,
    extra_note TEXT,
    adjustments JSONB NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(adjustments) = 'object'),
    condition_version INTEGER NOT NULL DEFAULT 1 CHECK (condition_version >= 1),
    condition_changed_at TIMESTAMPTZ,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK (pay_min <= pay_max),
    CHECK ((term_type IS NOT DISTINCT FROM 'SHORT') = (end_on IS NOT NULL)),
    CHECK (start_on < end_on),
    CHECK (extra_duties <@ ARRAY['MATERIALS', 'STUDENT_COUNSEL', 'PARENT_COUNSEL', 'STUDY_MANAGEMENT', 'NONE']),
    CHECK (NOT ('NONE' = ANY(extra_duties)) OR cardinality(extra_duties) = 1)
);

CREATE INDEX job_academy_status ON job_request (academy_id, status, id);
ALTER TABLE notification ADD CONSTRAINT notification_job_request_fkey
    FOREIGN KEY (job_request_id) REFERENCES job_request (id);

-- 수강 대상은 한 공고의 과목들에 공통으로 적용한다.
CREATE TABLE job_subject (
    job_request_id UUID NOT NULL REFERENCES job_request (id) ON DELETE CASCADE,
    subject_code TEXT NOT NULL CHECK (subject_code IN
        ('KOREAN', 'ENGLISH', 'MATH', 'SCIENCE', 'SOCIAL', 'ESSAY', 'MUSIC', 'ART', 'SPORTS', 'OTHER')),
    PRIMARY KEY (job_request_id, subject_code)
);

CREATE TABLE job_grade (
    job_request_id UUID NOT NULL REFERENCES job_request (id) ON DELETE CASCADE,
    grade_code TEXT NOT NULL CHECK (grade_code IN
        ('ELEM_LOW', 'ELEM_HIGH', 'M1', 'M2', 'M3', 'H1', 'H2', 'H3', 'ADULT')),
    PRIMARY KEY (job_request_id, grade_code)
);

-- 종료 시각은 포함하지 않는다. 예를 들어 17시 종료와 17시 시작은 함께 저장할 수 있다.
CREATE TABLE job_slot (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    job_request_id UUID NOT NULL REFERENCES job_request (id) ON DELETE CASCADE,
    weekday SMALLINT NOT NULL CHECK (weekday BETWEEN 1 AND 7),
    start_min SMALLINT NOT NULL,
    end_min SMALLINT NOT NULL,
    CHECK (0 <= start_min AND start_min < end_min AND end_min <= 1440),
    EXCLUDE USING gist (job_request_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&)
);
