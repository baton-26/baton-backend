package baton.batonback.region.infrastructure.query;

import baton.batonback.region.api.BoardAreas;
import baton.batonback.region.api.Regions;
import baton.batonback.region.domain.RegionLevel;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 기준 데이터만 사용해 시군구, 읍면동을 같은 비교 단위로 맞춘다. */
@Repository
@RequiredArgsConstructor
class JpaRegions implements Regions, BoardAreas {

    private final EntityManager em;

    /** 시군구 아래 근무지 코드만 찾는다. 임의의 접두어로 하위 지역을 추정하지 않는다. */
    @Override
    public List<String> children(String districtId) {
        return em.createQuery("""
                select r.id from RegionJpaEntity r where r.level = EUPMYEONDONG and r.parentId = :district
                """, String.class).setParameter("district", districtId).getResultList();
    }

    /** 지역 모듈 안에서만 법정동과 상위 시군구를 연결한다. */
    @Override
    public Map<String, Area> areas(Collection<String> ids) {
        if (ids.isEmpty()) return Map.of();
        return em.createQuery("""
                select r.id, r.name, d.id, d.name from RegionJpaEntity r
                join RegionJpaEntity d on d.id = r.parentId
                where r.id in :ids and r.level = EUPMYEONDONG and d.level = SIGUNGU
                """, Area.class).setParameter("ids", ids).getResultList().stream()
                .collect(Collectors.toMap(Area::id, Function.identity()));
    }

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
