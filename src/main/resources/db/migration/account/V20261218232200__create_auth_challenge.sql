-- 이메일 소유 확인, 비밀번호 재설정, 전화번호 확인 요청 한 건이다.
-- 일회성 비밀값은 원문을 저장하지 않고 해시(secret_digest)만 둔다.
CREATE TABLE auth_challenge (
    id              UUID        NOT NULL,
    account_id      UUID,
    identity_id     UUID,
    purpose         TEXT        NOT NULL,
    target          TEXT        NOT NULL,
    secret_digest   BYTEA       NOT NULL,
    failed_attempts INTEGER     NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    consumed_at     TIMESTAMPTZ,
    invalidated_at  TIMESTAMPTZ,
    CONSTRAINT auth_challenge_pkey PRIMARY KEY (id),
    CONSTRAINT auth_challenge_account_id_fkey FOREIGN KEY (account_id) REFERENCES account (id),
    CONSTRAINT auth_challenge_identity_id_fkey FOREIGN KEY (identity_id) REFERENCES auth_identity (id),
    -- 로그인 수단이 그 회원의 것인지 DB가 확인한다. 둘 중 하나라도 비어 있으면 검사하지 않는다.
    CONSTRAINT auth_challenge_account_id_identity_id_fkey FOREIGN KEY (account_id, identity_id)
        REFERENCES auth_identity (account_id, id),
    CONSTRAINT auth_challenge_purpose_check CHECK (purpose IN ('EMAIL_VERIFY', 'PASSWORD_RESET', 'PHONE_VERIFY'))
);
