package baton.batonback.academy.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 한 차례 제출한 학원 검수 건이다. 과거 검수 자료는 절대 덮어쓰지 않는다. */
public record Verification(UUID id, UUID academyId, UUID rootCaseId, int roundNo, int subjectVersion,
        AcademyDetails snapshot, Instant submittedAt, ReviewStatus status, Decision decision,
        UUID reviewer, Instant reviewedAt, long rowVersion) {

    /** 보완 요청에 대한 재신청만 같은 묶음에 새 회차로 남긴다. */
    public static Verification open(Academy academy, Verification previous, Instant now) {
        UUID id = UUID.randomUUID();
        boolean supplement = previous != null && previous.status == ReviewStatus.SUPPLEMENT_REQUESTED;
        var details = academy.details();
        // 원장만 쓰는 구분 이름은 검수 자료에 복제하지 않는다.
        var snapshot = new AcademyDetails(null, details.name(), details.regionId(), details.address(),
                details.contact(), details.businessId(), details.representativeName(), details.openedOn());
        return new Verification(id, academy.id(), supplement ? previous.rootCaseId : id,
                supplement ? previous.roundNo + 1 : 1, academy.verificationVersion(), snapshot, now,
                ReviewStatus.PENDING, null, null, null, 0);
    }

    /** 이미 처리한 회차는 바꾸지 않는다. */
    public Verification decide(UUID actor, long expected, Decision next, Instant now) {
        if (rowVersion != expected || status != ReviewStatus.PENDING) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return new Verification(id, academyId, rootCaseId, roundNo, subjectVersion, snapshot, submittedAt,
                next.status(), next, actor, now, rowVersion);
    }

    /** 승인에는 세 검사가 모두 필요하고 모든 결정에 신청자에게 보여 줄 이유가 필요하다. */
    public record Decision(ReviewStatus status, boolean checkBasicInfo, boolean checkBusiness,
            boolean checkAuthority, String reason, String internalNote) {

        /** 심사자가 선택할 수 있는 상태와 입력 길이를 제한한다. */
        public Decision {
            if (status == null || status == ReviewStatus.PENDING || status == ReviewStatus.NOT_SUBMITTED
                    || status == ReviewStatus.APPROVED && !(checkBasicInfo && checkBusiness && checkAuthority)
                    || reason == null || reason.isBlank() || reason.length() > 1000
                    || internalNote != null && internalNote.length() > 2000) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
        }

        /** 사유와 내부 메모는 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "Decision[가림]";
        }
    }
}
