package baton.batonback.academy.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 한 차례 제출한 학원 검수 건이다. 과거 검수 자료는 절대 덮어쓰지 않는다. */
public record Verification(UUID id, UUID academyId, UUID rootCaseId, VerificationType verificationType,
        int roundNo, int subjectVersion, AcademyDetails snapshot, Instant submittedAt,
        ReviewStatus status, Decision decision, UUID reviewer, Instant reviewedAt, long rowVersion) {

    /** 원장이 직접 신청할 때는 대기로 전환하기 전의 학원 상태와 직전 검수 결과가 일치해야 한다. */
    public static Verification submit(Academy academy, Verification previous, Instant now) {
        if (previous == null && academy.status() == ReviewStatus.NOT_SUBMITTED) {
            return pending(academy, VerificationType.INITIAL, null, now);
        }
        if (previous == null || !academy.id().equals(previous.academyId) || academy.status() != previous.status) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return switch (previous.status) {
            case SUPPLEMENT_REQUESTED -> pending(academy, previous.verificationType, previous, now);
            case REJECTED -> pending(academy, VerificationType.REAPPLICATION, null, now);
            default -> throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        };
    }

    /** 승인된 학원의 주요 정보 변경을 확인한 경우에는 수정과 함께 새 검수를 시작한다. */
    public static Verification reverify(Academy academy, Instant now) {
        return pending(academy, VerificationType.REVERIFICATION, null, now);
    }

    /** 보완일 때만 기존 묶음을 이어 가고, 새 회차에는 제출 당시의 정보만 보관한다. */
    private static Verification pending(Academy academy, VerificationType type, Verification supplement, Instant now) {
        UUID id = UUID.randomUUID();
        var details = academy.details();
        // 원장만 쓰는 구분 이름은 검수 자료에 복제하지 않는다.
        var snapshot = new AcademyDetails(null, details.name(), details.regionId(), details.address(),
                details.contact(), details.businessId(), details.representativeName(), details.openedOn());
        return new Verification(id, academy.id(), supplement == null ? id : supplement.rootCaseId, type,
                supplement == null ? 1 : supplement.roundNo + 1, academy.verificationVersion(), snapshot, now,
                ReviewStatus.PENDING, null, null, null, 0);
    }

    /** 이미 처리한 회차는 바꾸지 않는다. */
    public Verification decide(UUID actor, long expected, Decision next, Instant now) {
        if (rowVersion != expected || status != ReviewStatus.PENDING) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return new Verification(id, academyId, rootCaseId, verificationType, roundNo, subjectVersion,
                snapshot, submittedAt, next.status(), next, actor, now, rowVersion);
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
