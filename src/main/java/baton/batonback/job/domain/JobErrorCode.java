package baton.batonback.job.domain;

import baton.batonback.shared.ErrorCode;

/** 원장이 해결할 수 있는 구인 관련 오류를 구분한다. */
public enum JobErrorCode implements ErrorCode {

    /** 구인 공고가 있는 학원은 삭제할 수 없다. */
    JOB_REQUEST_EXISTS;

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
        return "구인 공고가 남아 있어 학원을 삭제할 수 없습니다. 작성 중인 초안을 먼저 삭제해 주세요.";
    }
}
