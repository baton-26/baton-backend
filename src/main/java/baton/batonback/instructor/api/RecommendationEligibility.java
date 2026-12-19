package baton.batonback.instructor.api;

import java.util.UUID;

/** 추천을 실제로 저장하는 트랜잭션에서 최신 구직 상태와 제외 조건을 확인한다. */
public interface RecommendationEligibility {

    /** 프로필을 잠근다. 지역은 학원의 소재지 코드, 이름과 번호는 학원의 비교용 키를 사용한다. */
    boolean lockAndCheck(UUID instructor, int expectedVersion, String nameKey, String regionId, String contactKey);

    /** 구직 중지와 별도로, 이미 진행 중인 건도 제외할 학원인지 대조한다. */
    boolean excluded(UUID instructor, String nameKey, String regionId, String contactKey);
}
