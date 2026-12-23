package baton.batonback.safety.api;

import baton.batonback.platform.CurrentUser;
import java.util.UUID;

/** 매칭 모듈이 당사자 검증 후 신고에 필요한 공개 항목만 골라 보존한다. */
public interface ReportEvidence {

    /** 계정과 공고 번호는 신고 대상을 정하는 용도이고 익명 사본에는 포함하지 않는다. */
    record Evidence(UUID counterpart, UUID job, String snapshot) {}

    /** 과거 회차도 같은 매칭의 당사자만 지정할 수 있다. */
    Evidence capture(CurrentUser user, UUID caseId, UUID roundId);
}
