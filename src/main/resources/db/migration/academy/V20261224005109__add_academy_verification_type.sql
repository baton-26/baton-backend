-- 검수 대상(kind)과 묶음의 시작 사유를 분리한다. 강사 검수에는 유형을 부여하지 않는다.
ALTER TABLE verification_case ADD COLUMN verification_type TEXT;

-- 회차가 연속되고 직전 묶음의 마지막 결정이 분명한 학원 이력만 이관한다.
-- 시각이 같을 때 무작위 UUID 순서로 신청 사유를 추정하지 않는다.
DO $$
BEGIN
    IF EXISTS (
        WITH history AS (
            SELECT root_case_id, round_no, submitted_at, reviewed_at, subject_version,
                   lag(root_case_id) OVER w AS prior_root,
                   lag(round_no) OVER w AS prior_round,
                   lag(status) OVER w AS prior_status,
                   lag(subject_version) OVER w AS prior_version,
                   lag(submitted_at) OVER w AS prior_submission,
                   lag(reviewed_at) OVER w AS prior_decision
            FROM verification_case WHERE kind = 'ACADEMY'
            WINDOW w AS (PARTITION BY academy_id ORDER BY submitted_at, id)
        )
        SELECT 1 FROM history
        WHERE submitted_at = prior_submission OR submitted_at < prior_decision
           OR reviewed_at < submitted_at OR subject_version < prior_version
           OR (round_no = 1 AND prior_status NOT IN ('APPROVED', 'REJECTED'))
           OR (round_no = 1 AND prior_status = 'APPROVED' AND subject_version = prior_version)
           OR (round_no > 1 AND (prior_status IS DISTINCT FROM 'SUPPLEMENT_REQUESTED'
                OR root_case_id IS DISTINCT FROM prior_root OR round_no <> prior_round + 1))
    ) THEN
        RAISE EXCEPTION 'Ambiguous academy verification history. Check submission order, decisions and rounds.';
    END IF;
END $$;

-- 모든 회차에서 직전 결과를 구한 뒤 1차만 추린다. 직전 묶음의 첫 결과는 보완 요청일 수 있다.
WITH history AS (
    SELECT id, round_no, lag(status) OVER (PARTITION BY academy_id ORDER BY submitted_at) AS prior_status
    FROM verification_case WHERE kind = 'ACADEMY'
)
UPDATE verification_case v SET verification_type = CASE
    WHEN h.prior_status IS NULL THEN 'INITIAL'
    WHEN h.prior_status = 'APPROVED' THEN 'REVERIFICATION'
    WHEN h.prior_status = 'REJECTED' THEN 'REAPPLICATION'
END
FROM history h
WHERE h.round_no = 1 AND v.kind = 'ACADEMY' AND v.root_case_id = h.id;

ALTER TABLE verification_case ADD CONSTRAINT verification_type_by_kind CHECK (
    (kind = 'ACADEMY' AND verification_type IS NOT NULL
        AND verification_type IN ('INITIAL', 'REVERIFICATION', 'REAPPLICATION'))
    OR (kind = 'INSTRUCTOR' AND verification_type IS NULL)
);

-- 구버전 앱은 새 칸을 보내지 않는다. 이미지 복귀 시에도 직전 결과와 보완 회차를 확인한다.
-- 새 앱은 유형을 직접 저장한다. 구버전 복귀 지원이 끝나면 이 호환 처리를 제거할 수 있다.
CREATE FUNCTION fill_legacy_academy_verification_type() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    prior RECORD;
BEGIN
    SELECT status, submitted_at, reviewed_at, subject_version, root_case_id, round_no, verification_type
    INTO prior FROM verification_case WHERE academy_id = NEW.academy_id
    ORDER BY submitted_at DESC, id DESC LIMIT 1;

    IF NOT FOUND AND NEW.round_no = 1 THEN
        NEW.verification_type := 'INITIAL';
    ELSIF NEW.submitted_at > prior.submitted_at AND NEW.submitted_at >= prior.reviewed_at
          AND NEW.subject_version >= prior.subject_version THEN
        IF NEW.round_no = 1 AND prior.status = 'APPROVED' AND NEW.subject_version > prior.subject_version THEN
            NEW.verification_type := 'REVERIFICATION';
        ELSIF NEW.round_no = 1 AND prior.status = 'REJECTED' THEN
            NEW.verification_type := 'REAPPLICATION';
        ELSIF prior.status = 'SUPPLEMENT_REQUESTED' AND NEW.root_case_id = prior.root_case_id
              AND NEW.round_no = prior.round_no + 1 THEN
            NEW.verification_type := prior.verification_type;
        END IF;
    END IF;
    -- 판별할 수 없는 NULL은 verification_type_by_kind 제약으로 거절한다.
    RETURN NEW;
END $$;

CREATE TRIGGER verification_type_for_legacy_insert
    BEFORE INSERT ON verification_case
    FOR EACH ROW WHEN (NEW.kind = 'ACADEMY' AND NEW.verification_type IS NULL)
    EXECUTE FUNCTION fill_legacy_academy_verification_type();
