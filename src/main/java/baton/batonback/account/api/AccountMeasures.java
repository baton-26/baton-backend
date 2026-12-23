package baton.batonback.account.api;

import java.util.UUID;

/** 제재 처리와 정지 해제를 회원 행을 기준으로 직렬화한다. */
public interface AccountMeasures {

    /** 처분 전에 계정을 잠그고 이미 탈퇴한 회원인지 확인한다. */
    boolean lock(UUID member);

    /** 정지와 진행 건 정리를 같은 트랜잭션에서 처리한다. */
    void suspend(UUID member, UUID actor);

    /** 마지막 정지까지 종료되었을 때만 회원 상태를 복원한다. */
    void resumeIfEligible(UUID member);
}
