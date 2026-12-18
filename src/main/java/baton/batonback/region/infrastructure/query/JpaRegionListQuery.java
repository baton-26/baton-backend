package baton.batonback.region.infrastructure.query;

import baton.batonback.region.application.query.RegionListQuery;
import baton.batonback.region.application.query.RegionSummary;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;

/**
 * 지역 선택 목록을 JPA로 조회한다. 엔티티를 거치지 않고 필요한 값만 결과 DTO로 바로 읽는다.
 *
 * <p>메서드마다 SELECT 한 번으로 끝나므로 트랜잭션을 열지 않는다.
 */
@Repository
class JpaRegionListQuery implements RegionListQuery {

    /** 조회 결과를 담을 DTO를 JPQL에서 가리키는 이름이다. */
    private static final String SUMMARY = RegionSummary.class.getName();

    /**
     * 이름의 가나다순, 이름이 같으면 지역 코드순이다.
     *
     * <p>DB의 정렬 규칙(collation)은 환경마다 다를 수 있어 DB에 맡기지 않고 여기에서 정렬한다.
     * 한글 음절은 문자 코드 순서가 가나다순과 같다. 한 번에 읽는 지역은 많아야 수십 곳이다.
     */
    private static final Comparator<RegionSummary> BY_NAME =
            Comparator.comparing(RegionSummary::name).thenComparing(RegionSummary::id);

    private final EntityManager entityManager;

    /**
     * @param entityManager JPA 조회 창구
     */
    JpaRegionListQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** {@inheritDoc} */
    @Override
    public List<RegionSummary> findTopLevel() {
        List<RegionSummary> regions = entityManager.createQuery(
                        "select new " + SUMMARY + "(r.id, r.name, r.level, r.parentId)"
                                + " from RegionJpaEntity r where r.parentId is null",
                        RegionSummary.class)
                .getResultList();
        return sorted(regions);
    }

    /** {@inheritDoc} */
    @Override
    public List<RegionSummary> findChildrenOf(String parentId) {
        List<RegionSummary> regions = entityManager.createQuery(
                        "select new " + SUMMARY + "(r.id, r.name, r.level, r.parentId)"
                                + " from RegionJpaEntity r where r.parentId = :parentId",
                        RegionSummary.class)
                .setParameter("parentId", parentId)
                .getResultList();
        return sorted(regions);
    }

    /**
     * 조회 결과를 정해진 순서로 정렬한 새 목록을 만든다.
     *
     * @param regions 조회 결과
     * @return 이름순으로 정렬한 변경할 수 없는 목록
     */
    private static List<RegionSummary> sorted(List<RegionSummary> regions) {
        return regions.stream().sorted(BY_NAME).toList();
    }
}
