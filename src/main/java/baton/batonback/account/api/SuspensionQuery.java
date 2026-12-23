package baton.batonback.account.api;

import java.time.Instant;
import java.util.UUID;

/** 회원은 정지 근거나 신고자 정보를 가져오지 않고 상태를 복원할 수 있는지만 확인한다. */
public interface SuspensionQuery {

    /** 정지 이력이 있고 현재 유효한 정지가 하나도 없을 때만 복원한다. */
    boolean completed(UUID member, Instant now);
}
