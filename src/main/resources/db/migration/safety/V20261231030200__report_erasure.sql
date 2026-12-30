-- 조사 중인 원문은 지울 수 없다. 종결 후에는 응답 형식을 유지하되 원문을 복원할 수 없게 한다.
ALTER TABLE abuse_report ADD COLUMN erased_at TIMESTAMPTZ;
ALTER TABLE abuse_report ADD CONSTRAINT resolved_report_erasure_check
    CHECK (erased_at IS NULL OR (status = 'RESOLVED' AND reported_snapshot = '{"erased":true}'::jsonb
           AND reason = '파기됨' AND resolution = '파기됨' AND reporter_reply = '파기됨' AND internal_note IS NULL));
CREATE INDEX abuse_report_retention_idx ON abuse_report (resolved_at, id)
    WHERE status = 'RESOLVED' AND erased_at IS NULL;

-- 과거 신고가 삭제된 후에도 이미 발급한 번호를 다시 쓰지 않는다.
CREATE TABLE report_number_counter (
    report_year INTEGER PRIMARY KEY,
    last_number BIGINT NOT NULL CHECK (last_number > 0)
);
INSERT INTO report_number_counter (report_year, last_number)
SELECT cast(left(report_no, 4) AS integer), max(cast(substring(report_no FROM 6) AS bigint))
FROM abuse_report GROUP BY 1;
