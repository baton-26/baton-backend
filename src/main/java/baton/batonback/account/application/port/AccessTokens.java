package baton.batonback.account.application.port;

import java.time.Instant;
import java.util.UUID;

/** 접근 토큰 생성과 서명 검증을 업무 흐름에서 분리한다. */
public interface AccessTokens {

    /** 검증한 회원과 기기를 짧은 기간 동안 연결한다. */
    String issue(Claims claims);

    /** 서명과 필수 필드를 검증한다. 만료만 된 경우는 로그인 상태 확인 후 따로 처리한다. */
    Claims parse(String token);

    /** 이름·연락처·이메일을 포함하지 않는 최소 정보다. */
    record Claims(UUID accountId, String role, int version, UUID sid, Instant expires) {}
}
