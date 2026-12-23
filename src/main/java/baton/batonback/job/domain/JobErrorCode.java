package baton.batonback.job.domain;

import baton.batonback.shared.ErrorCode;

/** 원장이 해결할 수 있는 구인 관련 오류를 구분한다. */
public enum JobErrorCode implements ErrorCode {

    /** 구인 공고가 있는 학원은 삭제할 수 없다. */
    JOB_REQUEST_EXISTS("구인 공고가 남아 있어 학원을 삭제할 수 없습니다."),
    JOB_ACADEMY_NOT_APPROVED("학원 인증이 승인되어야 모집을 시작하거나 재개할 수 있습니다."),
    JOB_REQUIRED_FIELDS_MISSING("모집에 필요한 항목을 모두 작성해 주세요."),
    JOB_CLOSES_AT_PASSED("모집 마감 시각이 지났습니다. 마감을 연장해 주세요.");

    private final String message;

    /** 공고와 학원의 현재 상태에 따라 원장이 취할 수 있는 조치를 안내한다. */
    JobErrorCode(String message) {
        this.message = message;
    }

    /** {@inheritDoc} */
    @Override
    public String code() {
        return name();
    }

    /** {@inheritDoc} */
    @Override
    public int status() {
        return 409;
    }

    /** {@inheritDoc} */
    @Override
    public String message() {
        return message;
    }
}
