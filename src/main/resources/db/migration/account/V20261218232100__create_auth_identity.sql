-- 회원이 가입할 때 고른 로그인 수단 한 건이다(구글, 카카오, 네이버, 이메일).
-- 이메일 로그인은 provider_subject에 로그인 이메일을, password_hash에 비밀번호 해시를 둔다.
CREATE TABLE auth_identity (
    id                 UUID        NOT NULL,
    account_id         UUID        NOT NULL,
    provider           TEXT        NOT NULL,
    provider_subject   TEXT        NOT NULL,
    password_hash      TEXT,
    -- 비밀번호를 바꿀 때만 올린다. 로그인할 때의 값과 다르면 그 로그인을 거절한다.
    credential_version INTEGER     NOT NULL DEFAULT 1,
    verified_at        TIMESTAMPTZ,
    created_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT auth_identity_pkey PRIMARY KEY (id),
    CONSTRAINT auth_identity_account_id_fkey FOREIGN KEY (account_id) REFERENCES account (id),
    -- 첫 버전에서는 회원 한 명이 로그인 수단을 하나만 가진다.
    CONSTRAINT auth_identity_account_id_key UNIQUE (account_id),
    -- 같은 공급자의 같은 식별자로 두 번 가입하지 못한다. 이메일 중복 가입도 이 제약이 막는다.
    CONSTRAINT auth_identity_provider_provider_subject_key UNIQUE (provider, provider_subject),
    -- auth_challenge가 (회원, 로그인 수단)을 함께 가리키는 외래 키의 대상이다.
    CONSTRAINT auth_identity_account_id_id_key UNIQUE (account_id, id),
    CONSTRAINT auth_identity_credential_version_check CHECK (credential_version >= 1),
    CONSTRAINT auth_identity_provider_check CHECK (provider IN ('GOOGLE', 'KAKAO', 'NAVER', 'EMAIL')),
    -- 이메일 로그인은 비밀번호 해시가 반드시 있고, 소셜 로그인은 없다.
    CONSTRAINT auth_identity_password_hash_check CHECK ((provider = 'EMAIL') = (password_hash IS NOT NULL))
);
