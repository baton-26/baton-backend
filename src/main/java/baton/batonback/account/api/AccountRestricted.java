package baton.batonback.account.api;

import java.util.UUID;

/** 계정 이용이 중단되면 같은 트랜잭션에서 활동을 정리한다. */
public record AccountRestricted(UUID member, boolean owner, UUID actor, Reason reason) {

    /** 정지는 재개 가능한 중지, 탈퇴는 영구 종료다. */
    public enum Reason { SUSPENSION, WITHDRAWAL }

    /** 공고 종료와 공개 동의 종료 사유를 구분한다. */
    public boolean withdrawn() {
        return reason == Reason.WITHDRAWAL;
    }
}
