package baton.batonback.account.api;

/** 파기 절차 도입 전에 탈퇴했던 회원을 정리한다. */
public interface PastWithdrawals {

    /** 기존 상태 전이나 알림을 다시 실행하지 않고 정리가 필요한 회원만 처리한다. */
    void erasePending();
}
