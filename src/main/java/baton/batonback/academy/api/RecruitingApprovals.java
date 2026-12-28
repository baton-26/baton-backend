package baton.batonback.academy.api;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** 추천 가능 시각만 제공하고 학원과 원장의 정보를 공개하지 않는다. */
public interface RecruitingApprovals {

    /** 현재 승인된 학원의 최종 승인 시각을 반환한다. 검수 중인 학원은 제외한다. */
    Map<UUID, Instant> approvedSince(Collection<UUID> academyIds);
}
