package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.ErrorCode;

/** 당사자가 본인의 회차를 확인한 경우에만 별도 접수 방법을 안내한다. */
public enum ReportError implements ErrorCode {
    REPORT_PERIOD_ENDED;

    /** 화면이 구분할 수 있는 고정 코드다. */
    @Override
    public String code() {
        return name();
    }

    /** 기존 회차는 확인됐지만 서비스 안에서 접수할 수 있는 기한이 지났다. */
    @Override
    public int status() {
        return 409;
    }

    /** 개인 정보나 내부 종료 사유를 노출하지 않는다. */
    @Override
    public String message() {
        return "면접 종료 후 90일이 지났습니다. 고객센터로 문의해 주세요.";
    }
}
