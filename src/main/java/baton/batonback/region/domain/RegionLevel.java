package baton.batonback.region.domain;

/**
 * 지역의 단계다. {@code region.level} 칸에 이름 그대로 저장하고 API 응답에도 그대로 준다.
 *
 * <p>위에서 아래로 한 단계씩 내려간다. 시·도만 상위 지역이 없다.
 */
public enum RegionLevel {

    /** 시·도. 예: 경상북도 */
    SIDO,

    /** 시·군·구. 예: 구미시 */
    SIGUNGU,

    /** 읍·면·동. 예: 원평동, 선산읍 */
    EUPMYEONDONG
}
