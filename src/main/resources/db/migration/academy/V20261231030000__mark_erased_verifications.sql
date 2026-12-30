-- 원장 탈퇴 뒤 회차와 결정만 보존하고, 파기된 사본은 검수 대기열에 표시하지 않는다.
ALTER TABLE verification_case ADD COLUMN erased_at TIMESTAMPTZ;
ALTER TABLE verification_case ADD CONSTRAINT verification_erasure_check
    CHECK (erased_at IS NULL OR (submitted_snapshot = '{}'::jsonb AND internal_note IS NULL));
