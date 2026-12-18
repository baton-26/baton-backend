package baton.batonback.region.application.query;

import baton.batonback.region.domain.RegionLevel;

/**
 * 지역 선택 목록에 쓰는 지역 한 곳의 조회 결과다.
 *
 * @param id 지역 코드. 법정동코드 10자리
 * @param name 그 단계의 지역 이름. 예: 원평동
 * @param level 지역 단계
 * @param parentId 상위 지역 코드. 시·도는 {@code null}
 */
public record RegionSummary(String id, String name, RegionLevel level, String parentId) {
}
