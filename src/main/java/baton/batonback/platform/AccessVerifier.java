package baton.batonback.platform;

/** 공통 필터에서 회원 모듈의 로그인 검사를 호출하는 경계다. */
public interface AccessVerifier {

    /** 전송 방식까지 로그인 기록과 같아야 한다. */
    CurrentUser verify(String accessToken, boolean app);
}
