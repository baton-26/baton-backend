# 04-2. 소셜 신규 가입 완료

[전체 목차](../README.md)

소셜 인증을 마친 신규 사용자가 역할과 약관을 제출해 회원가입과 로그인을 완료합니다.

<!-- rendered-sequence -->
![04-2. 소셜 신규 가입 완료](./images/04b-social-signup.svg)

[그림 크게 보기](./images/04b-social-signup.svg)

## 흐름 설명

1. 소셜 인증을 마친 브라우저에서 [가입 완료 API](../../social-login-api.md)에 원장 또는 강사 역할과 약관 동의를 보냅니다. 서버는 가입 허용 여부와 입력값을 먼저 검사합니다.
2. Redis에서 유효기간 10분인 가입 정보를 한 번만 꺼냅니다. 제공자와 회원 식별자는 이 정보에서 가져옵니다. 역할이나 약관에 오류가 있으면 임시 정보를 꺼내기 전에 요청을 거절하므로 사용자가 고쳐 보낼 수 있습니다.
3. 회원, 소셜 로그인 수단 하나, 약관 동의를 같은 DB 트랜잭션에서 저장합니다. 모두 저장한 뒤 [공통 로그인 처리](03-email-login.md)에서 회원 상태를 확인하고 기기별 기록을 만듭니다. 성공하면 임시 쿠키를 만료시키고 바톤 토큰 쿠키를 보냅니다.

## 설계 메모

- `account`, `auth_identity`, `terms_acceptance`를 사용합니다. 외부 서비스의 비밀번호나 토큰은 저장하지 않습니다. 로그인 수단이 다르면 이메일이 같아도 별도 계정입니다. 이메일 없이도 가입할 수 있으며, 확인한 주소만 알림에 사용합니다. 가입 후 [알림 이메일을 직접 확인하거나 변경](04c-notification-email.md)할 수 있습니다.
- 같은 임시 정보를 다시 쓰면 `400`입니다. 다른 브라우저에서 같은 계정으로 가입을 마친 경우 `(provider, provider_subject)` 고유 제약이 중복을 막고 `409`를 반환합니다.
- DB 저장 중 오류가 나면 가입 전체를 취소합니다. 커밋 뒤 Redis 저장이 실패하면 회원은 유지하고 `503`으로 응답합니다. 두 경우 모두 인증 쿠키를 발급하지 않습니다. 소셜 인증부터 다시 시작하면 이미 가입한 사용자는 기존 회원으로 로그인합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 소셜 가입 화면
    participant authFlow as 바톤 인증 처리
    participant loginStore as Redis
    participant mainDb as PostgreSQL
    webClient->>authFlow: 가입 쿠키·역할·약관 제출
    authFlow->>loginStore: 입력 검사 후 가입 정보 일회 사용
    loginStore-->>authFlow: 신원·로그인 유지 선택
    authFlow->>authFlow: 제공자 설정 재확인
    authFlow->>mainDb: 회원·소셜 수단·약관 동의 저장
    mainDb-->>authFlow: DB 트랜잭션 완료
    authFlow->>authFlow: 회원 상태 재확인 후 토큰·해시 생성
    authFlow->>loginStore: 기기별 로그인 기록과 해시 저장
    alt 저장 성공
        authFlow-->>webClient: 201 회원 정보와 토큰 쿠키
    else Redis 접근 실패
        authFlow-->>webClient: 503 새 토큰 없이 재시도 안내
        Note over authFlow,mainDb: 가입 기록 유지, 재시도 시 기존 회원 확인
    end
```

</details>
