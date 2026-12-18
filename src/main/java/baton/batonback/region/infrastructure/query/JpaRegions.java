package baton.batonback.region.infrastructure.query;

import baton.batonback.region.api.Regions;
import baton.batonback.region.domain.RegionLevel;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 기준 데이터만 사용해 시군구, 읍면동을 같은 비교 단위로 맞춘다. */
@Repository
@RequiredArgsConstructor
class JpaRegions implements Regions {

    private final EntityManager em;

    /** {@inheritDoc} */
    @Override
    public String district(String id) {
        if (id == null) {
            return null;
        }
        var row = em.createQuery("select r.level, r.parentId from RegionJpaEntity r where r.id = :id",
                Object[].class).setParameter("id", id).getSingleResultOrNull();
        if (row == null) {
            return null;
        }
        return switch ((RegionLevel) row[0]) {
            case SIGUNGU -> id;
            case EUPMYEONDONG -> (String) row[1];
            case SIDO -> null;
        };
    }
}
