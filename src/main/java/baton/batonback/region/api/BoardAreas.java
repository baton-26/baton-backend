package baton.batonback.region.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 공개 가능한 시군구와 강사용 읍면동을 법정동 코드 기준으로 구분한다. */
public interface BoardAreas {

    /** 상위 지역과 실제 근무지의 표시 이름이다. */
    record Area(String id, String name, String districtId, String districtName) {}

    /** 시군구 검색 대상인 하위 읍면동 코드만 반환한다. */
    List<String> children(String districtId);

    /** 공고 한 페이지의 근무지를 한 번에 읽는다. */
    Map<String, Area> areas(Collection<String> ids);
}
