-- 바톤을 쓰는 한 사람이다. 원장, 강사, 운영자가 모두 이 테이블에 들어간다.
-- 로그인에 쓰는 값(비밀번호 해시 등)은 auth_identity에 따로 둔다.
CREATE TABLE account (
    id                      UUID        NOT NULL,
    role                    TEXT        NOT NULL,
    status                  TEXT        NOT NULL,
    name                    TEXT,
    phone                   TEXT,
    phone_verified_at       TIMESTAMPTZ,
    email                   TEXT,
    email_verified_at       TIMESTAMPTZ,
    notify_new_match        BOOLEAN     NOT NULL DEFAULT TRUE,
    notify_interview_change BOOLEAN     NOT NULL DEFAULT TRUE,
    notify_email            BOOLEAN     NOT NULL DEFAULT TRUE,
    -- 상대에게 공개되는 정보를 바꿀 때 올리는 업무용 버전이다.
    info_version            INTEGER     NOT NULL,
    -- 같은 줄을 동시에 고칠 때 나중 저장을 거절하는 잠금 버전이다(낙관적 잠금).
    row_version             BIGINT      NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ NOT NULL,
    updated_at              TIMESTAMPTZ NOT NULL,
    withdrawn_at            TIMESTAMPTZ,
    erased_at               TIMESTAMPTZ,
    CONSTRAINT account_pkey PRIMARY KEY (id),
    CONSTRAINT account_role_check CHECK (role IN ('OWNER', 'INSTRUCTOR', 'OPERATOR')),
    CONSTRAINT account_status_check CHECK (status IN ('ACTIVE', 'SUSPENDED', 'WITHDRAWN'))
);
