package baton.batonback.region.web;

import baton.batonback.region.application.query.RegionSummary;
import baton.batonback.region.domain.RegionLevel;

import java.util.List;

/**
 * 지역 목록 조회 API의 응답이다.
 *
 * <p>모양은 다른 목록 API와 같다({@code docs/convention/api-convention.md} 7장). 다만 지역은 선택 상자에
 * 쓰는 짧은 목록이라 나누지 않고 한 번에 모두 주므로 {@code nextCursor}는 항상 {@code null}이다.
 *
 * @param items 지역 목록. 이름의 가나다순
 * @param nextCursor 다음 위치. 항상 {@code null}
 */
record RegionListResponse(List<Item> items, String nextCursor) {

    /**
     * 조회 결과를 응답으로 옮긴다.
     *
     * @param regions 조회한 지역 목록
     * @return 한 번에 모두 담은 응답
     */
    static RegionListResponse of(List<RegionSummary> regions) {
        return new RegionListResponse(regions.stream().map(Item::of).toList(), null);
    }

    /**
     * 응답에 담는 지역 한 곳이다.
     *
     * @param id 지역 코드. 법정동코드 10자리
     * @param name 그 단계의 지역 이름
     * @param level 지역 단계. {@code SIDO}, {@code SIGUNGU}, {@code EUPMYEONDONG}
     * @param parentId 상위 지역 코드. 시·도는 {@code null}
     */
    record Item(String id, String name, RegionLevel level, String parentId) {

        /**
         * 조회 결과 한 건을 응답 항목으로 옮긴다.
         *
         * @param region 조회한 지역
         * @return 응답 항목
         */
        static Item of(RegionSummary region) {
            return new Item(region.id(), region.name(), region.level(), region.parentId());
        }
    }
}
