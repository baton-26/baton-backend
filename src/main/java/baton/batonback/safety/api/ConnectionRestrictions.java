package baton.batonback.safety.api;

import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** 신고 사유나 차단 방향을 공개하지 않고 연결 제한 여부를 검사한다. */
public interface ConnectionRestrictions {

    /** 유효한 이용 정지가 적용 중인 회원만 반환한다. */
    Set<UUID> suspended(Collection<UUID> accounts, Instant now);

    /** 상대 중 어느 한쪽이라도 차단한 관계를 찾는다. */
    Set<UUID> blocked(UUID account, Collection<UUID> others, Instant now);
}
