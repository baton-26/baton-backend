package baton.batonback.account.api;

/** 파기 절차 도입 전에 탈퇴했던 회원을 정리한다. */
public interface PastWithdrawals {

    /** 한 묶음을 파기하고 회원 수를 반환한다. 더 이상 미처리 회원이 없으면 0이다. */
    int erasePending();
}
