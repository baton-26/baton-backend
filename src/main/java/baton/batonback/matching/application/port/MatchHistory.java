package baton.batonback.matching.application.port;

import baton.batonback.matching.domain.policy.PreviousMatch;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** 매칭에서 추천 자격에 필요한 과거 종료 결과만 조회한다. */
public interface MatchHistory {

    /** 이전 매칭이 없는 강사는 결과에 포함되지 않는다. */
    Map<UUID, PreviousMatch> previous(UUID job, Collection<UUID> candidates);
}
