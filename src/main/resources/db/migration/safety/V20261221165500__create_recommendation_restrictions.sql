-- 8단계의 차단 등록·신고 처리에 앞서 추천에서 현재 효력이 있는 제한을 검사한다.
CREATE TABLE account_block (
    id UUID PRIMARY KEY,
    blocker_id UUID NOT NULL REFERENCES account (id),
    blocked_id UUID NOT NULL REFERENCES account (id),
    started_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ,
    CHECK (blocker_id <> blocked_id),
    CHECK (ended_at IS NULL OR ended_at >= started_at)
);
CREATE UNIQUE INDEX account_block_current ON account_block (blocker_id, blocked_id) WHERE ended_at IS NULL;
CREATE INDEX account_block_reverse ON account_block (blocked_id, blocker_id) WHERE ended_at IS NULL;

CREATE TABLE account_sanction (
    id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES account (id),
    decided_by UUID NOT NULL REFERENCES account (id),
    -- 관련 신고 ID(report_id)는 신고 기능 구현 시 abuse_report 외래 키와 함께 추가한다.
    kind TEXT NOT NULL CHECK (kind IN ('WARNING', 'SUSPENSION')),
    reason TEXT NOT NULL,
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    CHECK (ends_at IS NULL OR ends_at > starts_at),
    CHECK (revoked_at IS NULL OR revoked_at >= starts_at)
);
CREATE INDEX account_sanction_active ON account_sanction (account_id, ends_at)
    WHERE revoked_at IS NULL AND kind = 'SUSPENSION';
