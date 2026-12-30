# 03. 이메일 로그인

[전체 목차](../README.md)

목적: 이메일 자격 증명을 확인하고 access 토큰과 refresh 토큰을 발급하며 Redis에 로그인 기록을 만듭니다.

<!-- rendered-sequence -->
![03. 이메일 로그인](./images/03-email-login.svg)

[그림 크게 보기](./images/03-email-login.svg)

## 흐름 설명

1. 사용자가 이메일과 비밀번호를 입력하면 백엔드는 EMAIL 로그인 수단과 현재 회원 상태를 조회합니다. "로그인 상태 유지"를 선택했는지도 함께 받습니다.
2. Spring Security로 비밀번호 해시를 검증하고, 이메일 인증 완료 여부와 탈퇴·정지 상태를 검사합니다. 정지는 [보호된 기능 요청](05-session-request.md)의 정지 확인과 같은 기준으로 판단합니다. 이메일 인증 전이면 로그인시키지 않고 인증 메일 재발송을 안내합니다. 탈퇴한 이메일과 미가입 주소, 비밀번호 오류에는 같은 `AUTH_INVALID_CREDENTIALS`를 반환합니다.
3. 공통 발급 단계에서 회원과 자격 증명 버전을 다시 확인하고 새 `sid`와 refresh 토큰을 만든 뒤 access JWT에 서명합니다. Redis에 refresh 해시·회원 ID·`credential_version`·만료 시각을 저장한 뒤에만 웹에 두 토큰을 `HttpOnly` 쿠키로 전달합니다.

## 설계 메모

- 관련 테이블은 `auth_identity`, `account`입니다. 정지 기록(`account_sanction`)은 `account`가 직접 읽지 않고 `SuspensionQuery`로 확인합니다. 로그인 기록은 [Redis 메모리](../../infrastructure.md#5-데이터-보존과-복구)에 둡니다. 저장을 확인할 수 없으면 `503 SERVICE_UNAVAILABLE`을 반환하고 새 토큰을 발급하지 않습니다.
- 확정 범위: 로그인 방식은 JWT + Redis 로그인 기록입니다. access 토큰은 서명된 JWT이며 회원 ID(`sub`), 역할, `sid`, `credential_version`과 표준 항목(발급자 `iss`, 대상 `aud`, 발급 시각 `iat`, 만료 시각 `exp`)만 담고 개인정보는 넣지 않습니다. refresh 토큰은 뜻이 없는 임의 문자열(`sid` + 난수)이며 Redis에는 해시만 둡니다.
- 확정 범위: 정지·탈퇴에 따른 접근 제한을 검사하며, 이메일이 같은 소셜 계정으로 자동 전환하거나 합치지 않습니다. 이메일 인증을 마친 뒤에만 로그인을 허용합니다.
- 확정 범위: "로그인 상태 유지"는 사용자가 고릅니다. 선택하지 않으면 브라우저를 닫을 때 쿠키가 사라지고, 선택하면 refresh 토큰의 유효 기간 동안 유지합니다.
- 확정 범위(2026-12-16): access 토큰은 RS256(RSA 2048비트 이상)으로 서명하고 `kid`로 키를 구분해 교체합니다. 유효 시간은 access 토큰 10분이고, 로그인 기록은 웹이 미사용 14일·최대 30일, 앱이 미사용 30일·최대 90일입니다. 웹에서 "로그인 상태 유지"를 선택하지 않으면 로그인 기록을 24시간까지만 유지합니다.
- 확정 범위(2026-12-18): 서명 키는 6개월마다 직접 교체하고, 유출이 의심되면 즉시 교체합니다. 비밀번호를 5번 연속 틀리면 15분 동안 로그인을 잠급니다. CSRF 방어는 Spring Security의 기본 CSRF 토큰 방식을 씁니다.
- 비밀번호 오류·미인증·제한된 계정에는 토큰을 발급하지 않습니다. 쿠키 보호(Secure, SameSite=Lax)와 CSRF 방어, 로그인 실패 제한은 Spring Security 설정으로 구체화합니다. 앱은 쿠키 대신 기기의 보안 저장소와 Authorization 헤더를 씁니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 로그인 화면
    participant authFlow as 바톤 인증 처리
    participant mainDb as PostgreSQL
    participant loginStore as Redis 로그인 기록
    webClient->>authFlow: 이메일·비밀번호·로그인 상태 유지 여부 제출
    authFlow->>mainDb: EMAIL 로그인 수단과 회원 상태 조회
    mainDb-->>authFlow: 비밀번호 해시·인증 여부·이용 상태·자격 증명 버전
    authFlow->>authFlow: 비밀번호와 이메일 인증 및 제재 검사
    alt 로그인 허용
        authFlow->>authFlow: 새 기기 토큰 생성 및 접근 JWT 서명
        authFlow->>loginStore: 해시와 기기별 로그인 기록 저장
        alt 저장 성공
            authFlow->>authFlow: 웹 응답 쿠키 구성
            authFlow-->>webClient: 토큰 쿠키와 로그인 결과
        else Redis 접근 실패
            authFlow-->>webClient: 503 새 토큰 없이 재시도 안내
        end
    else 이메일 인증 전
        authFlow-->>webClient: 인증 필요 안내와 재발송 경로
    else 비밀번호 오류 또는 이용 제한
        authFlow-->>webClient: 로그인 거절
    end
```

</details>
