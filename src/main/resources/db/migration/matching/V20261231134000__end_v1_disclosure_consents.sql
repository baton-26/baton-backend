-- 이전 안내에 대한 동의 사실과 종료 사유를 보존한다. 기존 철회 예약값도 유지한다.
ALTER TABLE disclosure_consent
    DROP CONSTRAINT disclosure_consent_end_reason_check,
    ADD CONSTRAINT disclosure_consent_end_reason_check CHECK (end_reason IN (
        'MATCH_CLOSED', 'HIRING_DISPUTED', 'BLOCKED', 'ACADEMY_EXCLUDED', 'SUSPENDED',
        'ACCOUNT_WITHDRAWN', 'INFO_CHANGED', 'REVERIFICATION', 'SCHEDULE_CHANGED', 'WITHDRAWN',
        'NOTICE_CHANGED'
    ));

-- v2 동의는 당사자가 새로 제출해야 한다. 서버 간 시각 차이가 있어도 종료 시각이 동의 시각보다 앞서지 않게 한다.
UPDATE disclosure_consent
SET ended_at = GREATEST(CURRENT_TIMESTAMP, agreed_at),
    end_reason = 'NOTICE_CHANGED'
WHERE notice_version = 'v1' AND ended_at IS NULL;
