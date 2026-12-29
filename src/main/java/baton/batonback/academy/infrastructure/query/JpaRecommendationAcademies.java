package baton.batonback.academy.infrastructure.query;

import baton.batonback.academy.api.RecommendationAcademies;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.region.api.Regions;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 학원명과 연락처의 비교 키를 캡슐화하고 구인 근무지와 학원 소재지를 구분한다. */
@Repository
@RequiredArgsConstructor
class JpaRecommendationAcademies implements RecommendationAcademies {

    private final EntityManager em;
    private final Regions regions;

    /** 제외 여부를 확실히 확인할 수 없는 학원은 추천을 보류한다. */
    @Override
    public Optional<School> find(UUID academyId) {
        var row = em.createQuery("""
                select a.ownerId, a.verificationStatus, a.nameKey, a.regionId, a.contactKey
                from AcademyJpaEntity a where a.id = :id
                """, Object[].class).setParameter("id", academyId).getSingleResultOrNull();
        if (row == null) return Optional.empty();
        String name = (String) row[2];
        String district = regions.district((String) row[3]);
        String phone = (String) row[4];
        if (name == null || name.isBlank() || district == null) return Optional.empty();
        return Optional.of(new School((UUID) row[0], row[1] == ReviewStatus.APPROVED,
                row[1] == ReviewStatus.PENDING || row[1] == ReviewStatus.SUPPLEMENT_REQUESTED,
                (other, area) -> name.equals(other) && district.equals(area),
                number -> phone != null && !phone.isBlank() && phone.equals(number)));
    }
}
