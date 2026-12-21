-- 최초 확정 시각은 재조율 후에도 보존한다. 재추천으로 새 면접이 열린 경우에만 다시 시작한다.
ALTER TABLE interview
    ADD COLUMN owner_confirmed_at TIMESTAMPTZ,
    ADD COLUMN first_confirmed_at TIMESTAMPTZ,
    ADD CONSTRAINT interview_confirmed_choice CHECK (
        state <> 'CONFIRMED' OR (selected_slot_id IS NOT NULL AND owner_confirmed_at IS NOT NULL)),
    ADD CONSTRAINT interview_owner_confirmation CHECK (
        owner_confirmed_at IS NULL OR
        (instructor_confirmed_at IS NOT NULL AND first_confirmed_at IS NOT NULL AND state <> 'SCHEDULING'));
