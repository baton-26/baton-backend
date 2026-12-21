-- 선택은 현재 회차에 실제로 제시한 후보 하나에만 연결된다.
ALTER TABLE interview
    ADD COLUMN selected_slot_id UUID,
    ADD COLUMN instructor_confirmed_at TIMESTAMPTZ,
    ADD CONSTRAINT interview_current_slot FOREIGN KEY (case_id, schedule_version, selected_slot_id)
        REFERENCES interview_slot (case_id, schedule_version, id),
    ADD CONSTRAINT interview_choice_pair CHECK ((selected_slot_id IS NULL) = (instructor_confirmed_at IS NULL));
