package baton.batonback.academy.domain;

/** 학원은 신청 전 상태도 가질 수 있다. 검수 회차는 대기부터 시작한다. */
public enum ReviewStatus {
    NOT_SUBMITTED, PENDING, SUPPLEMENT_REQUESTED, APPROVED, REJECTED
}
