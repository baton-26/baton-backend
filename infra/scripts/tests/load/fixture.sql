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
COMMIT;
