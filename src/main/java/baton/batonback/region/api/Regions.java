package baton.batonback.region.api;

/** 서비스가 지원하는 지역이며 시군구 이하인지 확인한다. */
public interface Regions {

    /** 지역이 유효하면 시군구 코드를 돌려주고 지원하지 않는 지역이면 null을 돌려준다. */
    String district(String regionId);
}
