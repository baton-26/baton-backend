package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.Standing;
import java.time.Instant;
import java.util.UUID;

/** 토큰 발급과 회원 상태 변경 간의 순서를 정한다. */
public interface AccountStates {

    /** 인증 수단 잠금 이후 회원을 잠가 발급과 정지의 순서를 정한다. */
    void lockForIssue(UUID id);

    /** 현재 상태를 잠금 획득 후 읽는다. */
    Standing lock(UUID id);

    /** 이미 잠근 행의 상태와 변경 시각을 갱신한다. */
    void save(Standing standing, Instant at);
}
