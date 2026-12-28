-- 기존 인증 요청과 목적은 유지하고 소셜 회원의 수신 주소 확인을 구분한다.
ALTER TABLE auth_challenge
    DROP CONSTRAINT auth_challenge_purpose_check,
    ADD CONSTRAINT auth_challenge_purpose_check
        CHECK (purpose IN ('EMAIL_VERIFY', 'PASSWORD_RESET', 'PHONE_VERIFY', 'NOTIFICATION_EMAIL_VERIFY')),
    ADD CONSTRAINT auth_challenge_notification_owner_check
        CHECK (purpose <> 'NOTIFICATION_EMAIL_VERIFY' OR (account_id IS NOT NULL AND identity_id IS NOT NULL));
