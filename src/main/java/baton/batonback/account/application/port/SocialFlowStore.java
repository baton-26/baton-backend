package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.SocialIdentity;
import java.time.Duration;

/** 인가 요청과 가입 대기를 로그인 기록과 다른 공간에 보관한다. */
public interface SocialFlowStore {

    /** 로그인 시작과 가입 대기는 각 단계의 발급 시점부터 계산한다. */
    Duration LIFETIME = Duration.ofMinutes(10);

    /** 브라우저·제공자·state를 묶은 키에 저장한다. */
    void begin(String key, Request request);

    /** 동시에 도착한 콜백 중 하나만 검증값을 꺼낸다. */
    Request consumeRequest(String key);

    /** 신규 가입에서만 쓸 검증 결과를 별도의 일회용 키에 저장한다. */
    void prepare(String key, Pending pending);

    /** 한 번 사용하거나 기한이 지난 가입 정보로 다시 가입할 수 없다. */
    Pending consumePending(String key);

    /** 제공자를 방문하기 전에 서버가 정한 요청 정보다. */
    record Request(SocialClient.Proof proof, boolean rememberMe) {}

    /** 신원과 로그인 유지 선택을 클라이언트에서 다시 받지 않는다. */
    record Pending(SocialIdentity identity, boolean rememberMe) {}
}
