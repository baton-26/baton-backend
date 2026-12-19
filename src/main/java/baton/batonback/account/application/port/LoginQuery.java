package baton.batonback.account.application.port;

import java.util.UUID;

/** 요청 검사용으로 비밀번호와 개인 정보를 제외한 최신 상태만 읽는다. */
public interface LoginQuery {

    /** 회원과 로그인 수단을 한 번에 조회한다. */
    State find(UUID id);

    /** 버전이 달라진 예전 기기와 비활성 회원을 구분한다. */
    record State(String role, String status, int version, boolean verified) {}
}
