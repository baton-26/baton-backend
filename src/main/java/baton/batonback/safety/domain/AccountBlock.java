package baton.batonback.safety.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 한 사람이 상대에게 건 차단이다. 반대 방향의 차단과 독립적으로 해제한다. */
public record AccountBlock(UUID id, UUID blocker, UUID blocked, Instant startedAt, Instant endedAt) {

    /** 같은 계정끼리는 차단할 수 없다. */
    public static AccountBlock start(UUID blocker, UUID blocked, Instant at) {
        if (blocker.equals(blocked)) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        return new AccountBlock(UUID.randomUUID(), blocker, blocked, at, null);
    }

    /** 처음 해제한 시각을 덮어쓰지 않는다. */
    public AccountBlock end(Instant at) {
        return endedAt == null ? new AccountBlock(id, blocker, blocked, startedAt, at) : this;
    }
}
