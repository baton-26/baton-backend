-- 장소를 따로 지정하지 않으면 면접을 진행하는 학원의 주소를 사용한다.
ALTER TABLE interview ADD COLUMN venue TEXT CHECK (venue IS NULL OR btrim(venue) <> '');

CREATE TABLE interview_slot (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES interview (case_id),
    schedule_version INTEGER NOT NULL CHECK (schedule_version > 0),
    start_at TIMESTAMPTZ NOT NULL,
    end_at TIMESTAMPTZ NOT NULL,
    proposed_by UUID NOT NULL REFERENCES account (id),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (case_id, schedule_version, id),
    UNIQUE (case_id, id),
    CHECK (isfinite(start_at) AND isfinite(end_at)),
    CHECK (mod(extract(epoch FROM start_at), 1800) = 0 AND mod(extract(epoch FROM end_at), 1800) = 0),
    CHECK (end_at >= start_at + INTERVAL '30 minutes'),
    -- 끝과 다음 시작이 같은 후보는 허용한다. 지난 회차와는 시간을 비교하지 않는다.
    EXCLUDE USING gist (case_id WITH =, schedule_version WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
);

CREATE INDEX interview_slot_by_start ON interview_slot (case_id, schedule_version, start_at);

-- 점검이 반복되어도 한 회차에 한 번만 재제시를 요청한다.
CREATE UNIQUE INDEX interview_expired_once ON progress_event (case_id, (details->>'scheduleVersion'))
    WHERE event_type = 'SLOTS_EXPIRED';
