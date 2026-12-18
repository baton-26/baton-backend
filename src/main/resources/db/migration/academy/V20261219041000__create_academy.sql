CREATE TABLE academy (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES account (id),
    region_id TEXT REFERENCES region (id),
    alias TEXT,
    name TEXT,
    name_key TEXT,
    contact TEXT,
    contact_key TEXT,
    address TEXT,
    business_id TEXT,
    representative_name TEXT,
    opened_on DATE,
    verification_status TEXT NOT NULL CHECK (verification_status IN
        ('NOT_SUBMITTED', 'PENDING', 'APPROVED', 'SUPPLEMENT_REQUESTED', 'REJECTED')),
    verification_version INTEGER NOT NULL DEFAULT 1 CHECK (verification_version >= 1),
    info_version INTEGER NOT NULL DEFAULT 1 CHECK (info_version >= 1),
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX academy_owner_list ON academy (owner_id, created_at, id);
CREATE INDEX academy_name_region ON academy (name_key, region_id);
CREATE INDEX academy_contact_lookup ON academy (contact_key);
