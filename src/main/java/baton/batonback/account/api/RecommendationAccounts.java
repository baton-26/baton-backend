package baton.batonback.account.api;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** 이름이나 로그인 정보를 읽지 않고 추천에 참여할 수 있는 계정인지 검사한다. */
public interface RecommendationAccounts {

    /** 공고 모집을 여는 트랜잭션에서 정지·탈퇴와 순서를 정한다. */
    boolean lockActiveOwner(UUID owner);

    /** 원장이 활성 계정인지 확인한다. */
    boolean activeOwner(UUID owner);

    /** 추천 목록에 등장하는 원장들의 현재 자격을 묶어서 검사한다. */
    Set<UUID> activeOwners(Collection<UUID> owners);

    /** 후보 중 활성 강사 계정만 남긴다. */
    Set<UUID> activeInstructors(Collection<UUID> instructors);
}
