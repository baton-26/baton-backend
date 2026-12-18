package baton.batonback.region.application.query;

import java.util.List;

/**
 * 지역 선택 목록을 조회한다.
 *
 * <p>화면은 시·도를 먼저 받고, 고른 지역의 코드를 넘겨 그 아래 단계를 차례로 받는다.
 * 목록은 이름의 가나다순이며, 이름이 같으면 지역 코드순이다.
 */
public interface RegionListQuery {

    /**
     * 상위 지역이 없는 지역, 곧 시·도 목록을 조회한다.
     *
     * @return 시·도 목록. 없으면 빈 목록
     */
    List<RegionSummary> findTopLevel();

    /**
     * 한 지역의 바로 아래 단계 지역을 조회한다.
     *
     * @param parentId 상위 지역 코드
     * @return 바로 아래 단계의 지역 목록. 없는 코드이거나 아래 단계가 없으면 빈 목록
     */
    List<RegionSummary> findChildrenOf(String parentId);
}
