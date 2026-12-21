-- 동의 대상은 해당 매칭 안의 후보여야 한다. 개인정보 원문은 복제하지 않는다.
CREATE TABLE disclosure_consent (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES match_case(id),
    side TEXT NOT NULL CHECK (side IN ('OWNER', 'INSTRUCTOR')),
    slot_id UUID NOT NULL,
    fields TEXT[] NOT NULL,
    notice_version TEXT NOT NULL CHECK (btrim(notice_version) <> ''),
    account_info_version INTEGER NOT NULL CHECK (account_info_version > 0),
    academy_info_version INTEGER CHECK (academy_info_version > 0),
    agreed_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ,
    end_reason TEXT CHECK (end_reason IN ('MATCH_CLOSED', 'HIRING_DISPUTED', 'BLOCKED', 'ACADEMY_EXCLUDED',
        'SUSPENDED', 'ACCOUNT_WITHDRAWN', 'INFO_CHANGED', 'REVERIFICATION', 'SCHEDULE_CHANGED', 'WITHDRAWN')),
    FOREIGN KEY (case_id, slot_id) REFERENCES interview_slot(case_id, id),
    CHECK ((side = 'OWNER') = (academy_info_version IS NOT NULL)),
    CHECK ((side = 'OWNER' AND fields = ARRAY['ACADEMY_NAME','ACADEMY_CONTACT','VENUE']) OR
           (side = 'INSTRUCTOR' AND fields = ARRAY['NAME','PHONE'])),
    CHECK ((ended_at IS NULL) = (end_reason IS NULL)),
    CHECK (ended_at IS NULL OR ended_at >= agreed_at)
);

CREATE UNIQUE INDEX disclosure_one_active ON disclosure_consent(case_id, side) WHERE ended_at IS NULL;
CREATE INDEX disclosure_history ON disclosure_consent(case_id, side, agreed_at);
