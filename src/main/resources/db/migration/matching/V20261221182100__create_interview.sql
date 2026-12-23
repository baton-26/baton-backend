-- 양측 희망 시 일정 조율을 시작한다. 후보·장소·진행 기록은 해당 기능의 마이그레이션에서 추가한다.
CREATE TABLE interview (
    case_id UUID PRIMARY KEY REFERENCES match_case (id),
    state TEXT NOT NULL CHECK (state IN ('SCHEDULING', 'CONFIRMED', 'CANCELLED', 'CLOSED')),
    schedule_version INTEGER NOT NULL CHECK (schedule_version > 0)
);
