CREATE TABLE instructor_profile (
    account_id UUID PRIMARY KEY REFERENCES account (id),
    search_status TEXT NOT NULL DEFAULT 'PAUSED' CHECK (search_status IN ('SEARCHING', 'PAUSED')),
    career_months INTEGER CHECK (career_months BETWEEN 0 AND 491),
    term_type TEXT CHECK (term_type IN ('LONG', 'SHORT', 'NEGOTIABLE')),
    available_from DATE,
    start_negotiable BOOLEAN NOT NULL DEFAULT false,
    available_until DATE,
    work_types TEXT[] NOT NULL DEFAULT '{}',
    min_hourly_pay BIGINT CHECK (min_hourly_pay > 0),
    min_monthly_pay BIGINT CHECK (min_monthly_pay > 0),
    min_lesson_pay BIGINT CHECK (min_lesson_pay > 0),
    extra_duties TEXT[],
    other_subject_name TEXT CHECK (char_length(other_subject_name) <= 20),
    intro TEXT,
    schedule_note TEXT,
    adjustments JSONB NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(adjustments) = 'object'),
    condition_version INTEGER NOT NULL DEFAULT 1 CHECK (condition_version >= 1),
    condition_changed_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK (available_until IS NULL OR (term_type IS NOT DISTINCT FROM 'SHORT'
        AND (available_from IS NULL OR available_from <= available_until))),
    CHECK (work_types <@ ARRAY['REGULAR', 'PART_TIME', 'SPECIAL', 'SUBSTITUTE', 'NEGOTIABLE']),
    CHECK (extra_duties <@ ARRAY['MATERIALS', 'STUDENT_COUNSEL', 'PARENT_COUNSEL', 'STUDY_MANAGEMENT', 'NONE']),
    CHECK (search_status <> 'SEARCHING' OR
        (completed_at IS NOT NULL AND career_months IS NOT NULL AND term_type IS NOT NULL
        AND cardinality(work_types) > 0 AND (start_negotiable OR available_from IS NOT NULL)
        AND num_nonnulls(min_hourly_pay, min_monthly_pay, min_lesson_pay) > 0))
);

ALTER TABLE verification_case ADD CONSTRAINT verification_case_instructor_fkey
    FOREIGN KEY (instructor_id) REFERENCES instructor_profile (account_id);

CREATE TABLE instructor_subject_grade (
    instructor_id UUID NOT NULL REFERENCES instructor_profile (account_id) ON DELETE CASCADE,
    subject_code TEXT NOT NULL CHECK (subject_code IN
        ('KOREAN', 'ENGLISH', 'MATH', 'SCIENCE', 'SOCIAL', 'ESSAY', 'MUSIC', 'ART', 'SPORTS', 'OTHER')),
    grade_code TEXT NOT NULL CHECK (grade_code IN
        ('ELEM_LOW', 'ELEM_HIGH', 'M1', 'M2', 'M3', 'H1', 'H2', 'H3', 'ADULT')),
    PRIMARY KEY (instructor_id, subject_code, grade_code)
);
CREATE INDEX instructor_teaching_lookup ON instructor_subject_grade (subject_code, grade_code, instructor_id);

CREATE TABLE instructor_region (
    instructor_id UUID NOT NULL REFERENCES instructor_profile (account_id) ON DELETE CASCADE,
    region_id TEXT NOT NULL REFERENCES region (id),
    PRIMARY KEY (instructor_id, region_id)
);
CREATE INDEX instructor_region_lookup ON instructor_region (region_id, instructor_id);

-- 인접한 [시작, 끝) 두 구간은 허용하며 겹치는 시간은 DB에서도 막는다.
CREATE TABLE instructor_slot (
    id UUID PRIMARY KEY,
    instructor_id UUID NOT NULL REFERENCES instructor_profile (account_id) ON DELETE CASCADE,
    weekday SMALLINT NOT NULL CHECK (weekday BETWEEN 1 AND 7),
    start_min SMALLINT NOT NULL,
    end_min SMALLINT NOT NULL,
    CHECK (0 <= start_min AND start_min < end_min AND end_min <= 1440),
    EXCLUDE USING gist (instructor_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&)
);

-- 학원 가입 여부를 확인하지 않고 입력값과 비교 키만 보관한다.
CREATE TABLE instructor_excluded_academy (
    id UUID PRIMARY KEY,
    instructor_id UUID NOT NULL REFERENCES instructor_profile (account_id) ON DELETE CASCADE,
    academy_name TEXT NOT NULL,
    region_id TEXT NOT NULL REFERENCES region (id),
    phone TEXT,
    name_key TEXT NOT NULL CHECK (name_key <> ''),
    phone_key TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (instructor_id, name_key, region_id)
);
CREATE INDEX excluded_phone_lookup ON instructor_excluded_academy (instructor_id, phone_key)
    WHERE phone_key IS NOT NULL;
