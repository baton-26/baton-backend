package baton.batonback.academy.api;

import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** 학원 식별 정보는 공개하지 않고 제외 여부를 확인하는 함수만 전달한다. */
public interface RecommendationAcademies {

    /** 검수 중에도 기존 추천의 학원 제외 여부는 다시 확인할 수 있다. */
    Optional<School> find(UUID academyId);

    /** 학원명은 소재 시군구까지 같아야 하고, 연락처는 단독으로 대조한다. */
    record School(UUID owner, boolean approved, boolean reviewPending, BiPredicate<String, String> sameNameAndDistrict,
            Predicate<String> sameContact) {}
}
