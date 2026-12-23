-- 시간순으로 필요한 모집 중 공고만 찾는다. 중지·종료 공고는 인덱스에서 빠진다.
CREATE INDEX job_open_deadlines ON job_request (closes_at, id) WHERE status = 'OPEN';
