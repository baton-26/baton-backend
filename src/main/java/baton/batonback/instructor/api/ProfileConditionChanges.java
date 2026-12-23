package baton.batonback.instructor.api;

import baton.batonback.instructor.api.RecommendationInstructors.Profile;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 강사의 조건 변경을 매칭에 전달한다. 상대 정보와 응답은 경계 밖으로 내보내지 않는다. */
public interface ProfileConditionChanges {

    /** 등록된 조건과 검증한 변경안이다. 사적인 안내 문구는 양식 식별값에만 반영한다. */
    record Revision(UUID id, UUID formKey, boolean changed, Profile before, Profile after) {}

    /** 새 응답 기한은 다시 물어볼 추천에만 존재한다. */
    record Target(int matchNo, String action, Instant expiresAt) {}

    /** 변경 저장 전 확인할 건수와 익명 대상 목록이다. */
    record Impact(String confirmation, long reconfirm, long end, long keep, long cancel, List<Target> targets) {}

    /** 변경 없이 현재 조건에 미치는 영향만 확인한다. */
    Impact preview(Revision revision, Instant now);

    /** 현재 대상을 다시 확인하고 같은 트랜잭션에서 후속 변경을 반영한다. */
    void apply(Revision revision, String confirmation, Instant now);
}
