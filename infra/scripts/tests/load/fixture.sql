-- 테스트 전용 원장과 강사만 있는 새 DB에서 가상 사용자마다 별도 계정과 로그인 수단을 만든다.
BEGIN;
DO $$
BEGIN
    IF (SELECT count(*) FROM account) <> 2 OR
       (SELECT count(*) FROM auth_identity WHERE verified_at IS NOT NULL AND
         provider_subject IN ('owner@example.test','instructor@example.test')) <> 2 THEN
        RAISE EXCEPTION '부하 시험용 초기 DB가 아닙니다.';
    END IF;
END $$;

WITH members AS (
    INSERT INTO account (id, role, status, email, email_verified_at, info_version, created_at, updated_at)
    SELECT gen_random_uuid(), CASE WHEN n % 2 = 0 THEN 'INSTRUCTOR' ELSE 'OWNER' END,
           'ACTIVE', 'load' || n || '@example.test', now(), 1, now(), now()
    FROM generate_series(1, :members) AS n
    RETURNING id, email
)
INSERT INTO auth_identity (id, account_id, provider, provider_subject, password_hash, verified_at, created_at)
SELECT gen_random_uuid(), m.id, 'EMAIL', m.email, a.password_hash, now(), now()
FROM members m CROSS JOIN auth_identity a
WHERE a.provider_subject='owner@example.test' AND a.provider='EMAIL';

-- 원장·강사 한 쌍마다 응답 대기 공고와 면접 조율 공고를 따로 만든다.
-- ID와 문구가 쌍마다 다르므로 다른 계정의 캐시를 받으면 바로 실패한다.
CREATE TEMP TABLE pairs ON COMMIT DROP AS
SELECT n, o.id AS owner_id, i.id AS teacher, gen_random_uuid() AS academy
FROM generate_series(1, :members / 2) AS n
JOIN account o ON o.email = 'load' || (2*n-1) || '@example.test' AND o.role = 'OWNER'
JOIN account i ON i.email = 'load' || (2*n) || '@example.test' AND i.role = 'INSTRUCTOR';

INSERT INTO academy (id, owner_id, region_id, alias, name, name_key, address, verification_status, created_at, updated_at)
SELECT academy, owner_id, '4719010100', '모의학원' || n, '시험학원' || n, '시험학원' || n,
       '시험 전용 장소', 'APPROVED', now(), now() FROM pairs;

INSERT INTO instructor_profile (account_id, search_status, career_months, term_type, start_negotiable,
    work_types, min_hourly_pay, extra_duties, intro, condition_changed_at, completed_at, updated_at)
SELECT teacher, 'SEARCHING', 36, 'LONG', true, '{PART_TIME}', 29000, '{NONE}', '가상 강사 ' || n,
       now(), now(), now() FROM pairs;
INSERT INTO instructor_region SELECT teacher, '4719010100' FROM pairs;
INSERT INTO instructor_subject_grade SELECT teacher, 'MATH', 'M1' FROM pairs;
INSERT INTO instructor_slot SELECT gen_random_uuid(), teacher, 1, 840, 960 FROM pairs;

CREATE TEMP TABLE cases ON COMMIT DROP AS
SELECT p.*, gen_random_uuid() AS job, matched, 700000 + n + (CASE WHEN matched THEN 1000 ELSE 0 END) AS code,
       ('00000000-0000-4000-8000-' || lpad((2*n + matched::int)::text, 12, '0'))::uuid AS id
FROM pairs p CROSS JOIN (VALUES (false), (true)) v(matched);

INSERT INTO job_request (id, academy_id, title, work_region_id, status, headcount, work_type, pay_unit,
    pay_min, pay_max, term_type, start_negotiable, closes_at, min_career_months, extra_duties,
    condition_changed_at, created_at, updated_at)
SELECT job, academy, '가상 수학 공고 ' || code, '4719010100', 'OPEN', 1, 'PART_TIME', 'HOURLY',
       30000, 35000, 'LONG', true, now()+interval '30 days', 12, '{NONE}', now(), now(), now() FROM cases;
INSERT INTO job_subject SELECT job, 'MATH' FROM cases;
INSERT INTO job_grade SELECT job, 'M1' FROM cases;
INSERT INTO job_slot SELECT gen_random_uuid(), job, 1, 840, 960 FROM cases;

INSERT INTO match_case (id, job_request_id, instructor_id, owner_id, match_no, source, state, created_at, updated_at)
SELECT id, job, teacher, owner_id, code, 'SERVER', CASE WHEN matched THEN 'INTERVIEWING' ELSE 'RESPONDING' END,
       now(), now() FROM cases;

-- AnonymousSnapshot처럼 공개할 조건만 담고 개인 식별자는 넣지 않는다.
INSERT INTO match_round (id, case_id, round_no, kind, sent_at, expires_at, job_version, instructor_version,
    match_grade, owner_intent, owner_intent_at, instructor_intent, instructor_intent_at, outcome, closed_at, snapshot)
SELECT gen_random_uuid(), id, 1, 'RECOMMEND', now(), now()+interval '2 days', 1, 1, 'EXACT',
       CASE WHEN matched THEN 'WANT' END, CASE WHEN matched THEN now() END,
       CASE WHEN matched THEN 'WANT' END, CASE WHEN matched THEN now() END,
       CASE WHEN matched THEN 'MATCHED' END, CASE WHEN matched THEN now() END,
       '{
          "offer": {
            "subjects": ["MATH"], "grades": ["M1"], "workType": "PART_TIME", "region": "4719010100",
            "slots": [{"weekday": 1, "startMin": 840, "endMin": 960}],
            "period": {"type": "LONG", "start": null, "flexibleStart": true, "end": null},
            "payUnit": "HOURLY", "payMin": 30000, "payMax": 35000, "minCareerMonths": 12,
            "duties": ["NONE"], "adjustments": {}
          },
          "preference": {
            "teaching": [{"subject": "MATH", "grade": "M1"}], "regions": ["4719010100"],
            "workTypes": ["PART_TIME"], "slots": [{"weekday": 1, "startMin": 840, "endMin": 960}],
            "period": {"type": "LONG", "start": null, "flexibleStart": true, "end": null},
            "minimumPay": {"HOURLY": 29000}, "careerMonths": 36, "duties": ["NONE"], "adjustments": {}
          },
          "gaps": []
        }'::jsonb FROM cases;
INSERT INTO interview (case_id, state, schedule_version)
SELECT id, 'SCHEDULING', 1 FROM cases WHERE matched;
COMMIT;
