package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import java.time.Duration;

/** 인가 요청, 가입 대기와 탈퇴 확인 대기를 로그인 기록과 분리해 보관한다. */
public interface SocialFlowStore {

    /** 로그인 시작과 가입 대기는 각 단계의 발급 시점부터 계산한다. */
    Duration LIFETIME = Duration.ofMinutes(10);

    /** 탈퇴 복귀 직후 최종 확인할 때까지만 인가 코드를 보관한다. 제공자의 코드 만료가 우선한다. */
    Duration WITHDRAWAL_LIFETIME = Duration.ofMinutes(1);

    /** 브라우저·제공자·state를 묶은 키에 저장한다. */
    void begin(String key, Request request);

    /** 동시에 도착한 콜백 중 하나만 검증값을 꺼낸다. */
    Request consumeRequest(String key);

    /** 신규 가입에서만 쓸 검증 결과를 별도의 일회용 키에 저장한다. */
    void prepare(String key, Pending pending);

    /** 한 번 사용하거나 기한이 지난 가입 정보로 다시 가입할 수 없다. */
    Pending consumePending(String key);

    /** 가입 정보와 분리된 키에 탈퇴 전용 코드 교환 정보를 짧게 저장한다. */
    void prepareWithdrawal(String key, Withdrawal withdrawal);

    /** 같은 회원과 기기가 한 번만 최종 확인할 수 있다. */
    Withdrawal consumeWithdrawal(String key);

    /** 일반 로그인에는 탈퇴 요청 회원·기기를 묶은 해시가 없다. */
    record Request(SocialClient.Proof proof, boolean rememberMe, String withdrawalBinding) {}

    /** 최종 POST에서만 코드를 교환한다. 제공자 접근·갱신 토큰은 저장하지 않는다. */
    record Withdrawal(AuthProvider provider, String state, SocialClient.Proof proof, String code) {
        /** 인가 정보가 오류 메시지나 로그에 나타나지 않게 한다. */
        @Override
        public String toString() {
            return "Withdrawal[가림]";
        }
    }

    /** 신원과 로그인 유지 선택을 클라이언트에서 다시 받지 않는다. */
    record Pending(SocialIdentity identity, boolean rememberMe) {}
}
