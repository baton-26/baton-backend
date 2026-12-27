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

    /** PKCE와 OpenID Connect의 검증값은 로그인마다 새로 생성한다. */
    record Proof(String verifier, String nonce) {

        /** 인가 요청의 검증값을 숨긴다. */
        @Override
        public String toString() {
            return "Proof[가림]";
        }
    }
}
