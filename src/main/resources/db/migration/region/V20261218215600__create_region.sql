-- 학원 소재지, 강사 희망 지역, 공고 근무 지역이 함께 쓰는 지역 코드다.
-- 코드는 행정안전부 법정동코드 10자리를 그대로 쓴다(시·도 2자리 + 시·군·구 3자리 + 읍·면·동 3자리 + 리 2자리).
-- 리 단위는 넣지 않으므로 끝 두 자리는 항상 00이다.
CREATE TABLE region (
    id        TEXT NOT NULL,
    parent_id TEXT,
    name      TEXT NOT NULL,
    level     TEXT NOT NULL,
    CONSTRAINT region_pkey PRIMARY KEY (id),
    CONSTRAINT region_parent_id_fkey FOREIGN KEY (parent_id) REFERENCES region (id),
    -- 앞자리 0을 잃지 않도록 숫자가 아닌 문자로 저장하고 자릿수를 검사한다.
    CONSTRAINT region_id_format_check CHECK (id ~ '^[0-9]{10}$'),
    CONSTRAINT region_level_check CHECK (level IN ('SIDO', 'SIGUNGU', 'EUPMYEONDONG')),
    -- 시·도만 상위 지역이 없고, 그 아래 단계는 반드시 상위 지역을 가진다.
    CONSTRAINT region_parent_by_level_check CHECK ((level = 'SIDO') = (parent_id IS NULL))
);

-- 상위 지역으로 그 아래 지역 목록을 찾는다.
CREATE INDEX region_parent_id_idx ON region (parent_id);
