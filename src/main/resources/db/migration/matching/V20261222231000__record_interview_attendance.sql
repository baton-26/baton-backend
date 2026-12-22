-- 진행 여부를 확정 일정에만 묶는다. 재조율 시 이전 회차의 기록은 운영자 전용 이력에 보존한다.
ALTER TABLE interview
    ADD COLUMN held_status TEXT CHECK (held_status IN ('HELD', 'NOT_HELD')),
    ADD COLUMN not_held_reason TEXT CHECK (not_held_reason IN ('CANCELLED', 'NO_SHOW', 'OTHER')),
    ADD COLUMN held_recorded_by UUID REFERENCES account(id),
    ADD COLUMN held_recorded_at TIMESTAMPTZ,
    ADD CONSTRAINT interview_attendance_complete CHECK (
        (held_status IS NULL AND not_held_reason IS NULL AND held_recorded_by IS NULL AND held_recorded_at IS NULL)
        OR (held_status IS NOT NULL AND state = 'CLOSED' AND owner_confirmed_at IS NOT NULL
            AND held_recorded_by IS NOT NULL AND held_recorded_at IS NOT NULL
            AND ((held_status = 'NOT_HELD') = (not_held_reason IS NOT NULL)))
    );

CREATE UNIQUE INDEX interview_attendance_version ON progress_event(case_id, (details->>'scheduleVersion'))
    WHERE event_type = 'INTERVIEW_ATTENDANCE';
