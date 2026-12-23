-- 기존 경고·정지 이력은 신고 없이 만들어졌을 수 있다.
ALTER TABLE account_sanction
    ADD COLUMN report_id UUID REFERENCES abuse_report(id),
    ADD COLUMN revoked_by UUID REFERENCES account(id),
    ADD COLUMN revoke_reason TEXT,
    ADD CONSTRAINT one_sanction_per_report UNIQUE(report_id),
    ADD CONSTRAINT sanction_release_record CHECK (report_id IS NULL OR
        ((revoked_at IS NULL AND revoked_by IS NULL AND revoke_reason IS NULL) OR
         (kind='SUSPENSION' AND revoked_at IS NOT NULL AND revoked_by IS NOT NULL AND
          revoke_reason IS NOT NULL AND btrim(revoke_reason) <> '')));
