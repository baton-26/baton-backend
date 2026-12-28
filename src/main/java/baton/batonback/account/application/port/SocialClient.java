package baton.batonback.account.application.port;

import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import java.net.URI;

/** 서버에 등록한 제공자만 인가 주소를 만들고 신원을 검증할 수 있다. */
public interface SocialClient {

    /** 이 클라이언트의 고정 제공자다. */
    AuthProvider provider();

    /** 등록된 복귀 주소와 일회성 검증값을 사용해 인가 주소를 만든다. */
    URI authorize(String state, Proof proof);

    /** 서버에서 코드를 교환하고 검증한 신원만 업무 계층에 전달한다. */
    SocialIdentity authenticate(String state, Proof proof, String code);

    /** 탈퇴용으로 제공자에게 로그인 화면 또는 계정 선택 화면을 요청한다. */
    URI authorizeWithdrawal(String state, Proof proof);

    /** 이번 인가 요청으로 소셜 신원을 검증한다. 외부 연결 해제는 로컬 탈퇴 커밋 후에만 실행한다. */
    Reauthentication reauthenticate(String state, Proof proof, String code);

    /** 외부 인증 정보 원문은 인프라 계층에서만 다루며 연결 해제 동작은 저장하지 않는다. */
    record Reauthentication(SocialIdentity identity, Runnable disconnect) {
        /** 진단 메시지에도 외부 회원과 일회용 권한을 표시하지 않는다. */
        @Override
        public String toString() {
            return "Reauthentication[가림]";
        }
    }

    /** PKCE와 OpenID Connect의 검증값은 로그인마다 새로 생성한다. */
    record Proof(String verifier, String nonce) {

        /** 인가 요청의 검증값을 숨긴다. */
        @Override
        public String toString() {
            return "Proof[가림]";
        }
    }
}
