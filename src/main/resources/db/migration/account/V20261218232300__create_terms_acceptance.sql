-- 회원이 어떤 약관의 어떤 버전에 동의했는지 남기는 기록이다. 다시 동의하거나 철회한 이력도 보존한다.
CREATE TABLE terms_acceptance (
    id            UUID        NOT NULL,
    account_id    UUID        NOT NULL,
    terms_type    TEXT        NOT NULL,
    terms_version TEXT        NOT NULL,
    agreed_at     TIMESTAMPTZ NOT NULL,
    withdrawn_at  TIMESTAMPTZ,
    CONSTRAINT terms_acceptance_pkey PRIMARY KEY (id),
    CONSTRAINT terms_acceptance_account_id_fkey FOREIGN KEY (account_id) REFERENCES account (id)
);

-- 같은 약관의 같은 버전에 유효한 동의는 회원당 한 건만 둔다. 철회한 기록은 여러 건 남을 수 있다.
CREATE UNIQUE INDEX terms_acceptance_active_key
    ON terms_acceptance (account_id, terms_type, terms_version)
    WHERE withdrawn_at IS NULL;
