package baton.batonback.safety.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 차단 등록과 해제에 필요한 한 방향의 기록만 다룬다. */
public interface BlockRepository {

    /** 프로필 잠금 뒤 중복 요청을 확인한다. */
    Optional<AccountBlock> active(UUID member, UUID peer);

    /** 해제한 항목도 같은 사용자의 재요청을 확인할 때만 읽는다. */
    Optional<AccountBlock> lock(UUID member, UUID id);

    /** 본인의 활성 차단을 최신순으로 읽는다. */
    List<AccountBlock> list(UUID member, UUID cursor, int limit);

    /** 처음 등록한 차단을 보존한다. */
    void insert(AccountBlock block);

    /** 소유자와 기존 ID를 유지하고 종료 시각만 저장한다. */
    void end(AccountBlock block);
}
