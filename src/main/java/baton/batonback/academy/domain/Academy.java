package baton.batonback.academy.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.LocalDate;
import java.util.UUID;

/** 원장 본인의 학원 정보와 검수·공개 정보 버전이 바뀌는 규칙이다. */
public record Academy(UUID id, UUID ownerId, AcademyDetails details, ReviewStatus status,
        int verificationVersion, int infoVersion, long rowVersion) {

    /** 다른 원장에게 학원 존재를 알리지 않는다. */
    public void requireOwner(UUID actor) {
        if (!ownerId.equals(actor)) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    /** 화면에서 읽은 뒤 바뀐 값을 덮어쓰지 않는다. */
    public void expect(Long expected) {
        if (expected == null || expected != rowVersion) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 검수 중 본문 변경은 막고 승인 뒤 중요 변경은 명시적인 확인을 받는다. */
    public Academy edit(AcademyDetails next, boolean confirm) {
        boolean review = details.needsReview(next);
        boolean disclosed = details.changesDisclosure(next);
        boolean reopen = review && status == ReviewStatus.APPROVED;
        if (review && status == ReviewStatus.PENDING || reopen && !confirm) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        if ((status == ReviewStatus.APPROVED || status == ReviewStatus.PENDING) && next.contact() == null) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        return new Academy(id, ownerId, next, reopen ? ReviewStatus.NOT_SUBMITTED : status,
                verificationVersion + (review ? 1 : 0), infoVersion + (disclosed ? 1 : 0), rowVersion);
    }

    /** 학원 정보가 달라졌다면 사용자가 새 내용을 보고 다시 요청해야 한다. */
    public Academy submit(int seenVersion, LocalDate today) {
        if (verificationVersion != seenVersion || status == ReviewStatus.PENDING || status == ReviewStatus.APPROVED) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        details.requireComplete(today);
        return changeStatus(ReviewStatus.PENDING);
    }

    /** 이전 회차로 현재 정보를 승인하는 것을 막는다. */
    public Academy reviewed(Verification review) {
        if (!id.equals(review.academyId()) || status != ReviewStatus.PENDING
                || verificationVersion != review.subjectVersion() || review.status() == ReviewStatus.PENDING) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return changeStatus(review.status());
    }

    /** 상태만 바꿀 때 조건 버전은 유지한다. */
    private Academy changeStatus(ReviewStatus next) {
        return new Academy(id, ownerId, details, next, verificationVersion, infoVersion, rowVersion);
    }
}
