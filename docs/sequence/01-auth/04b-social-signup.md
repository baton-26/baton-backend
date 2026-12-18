# 04-2. 소셜 신규 가입 완료

[전체 목차](../README.md)

목적: 소셜 신원이 확인된 신규 사용자의 역할과 약관 동의를 받아 바톤 회원을 만듭니다.

<!-- rendered-sequence -->
![04-2. 소셜 신규 가입 완료](./images/04b-social-signup.svg)

[그림 크게 보기](./images/04b-social-signup.svg)

## 흐름 설명

1. 사용자가 원장 또는 강사 역할과 약관 동의를 제출합니다. 백엔드는 소셜 제공자 식별자를 화면 입력값 대신 앞 단계에서 검증해 둔 임시 정보에서 가져옵니다.
2. 회원, 가입에 사용한 소셜 로그인 수단 하나, 약관 동의를 같은 DB 트랜잭션으로 저장합니다.
3. DB 저장이 끝나면 임시 가입 정보를 종료하고 [Redis 로그인 기록](03-email-login.md)을 만듭니다. 저장 성공 후에만 토큰을 전달합니다. 원장의 학원 등록·검수와 강사의 프로필 작성은 이후 단계입니다.

## 설계 메모

- 관련 테이블: `account`, `auth_identity`, `terms_acceptance`. 소셜 로그인 수단에는 소셜 서비스의 비밀번호를 저장하지 않습니다.
- 확정 범위: 기존 회원에 로그인 수단을 추가하는 기능이 아닙니다. `(provider, provider_subject)`의 고유 제약으로 같은 제공자 계정이 중복 등록되지 않도록 합니다.
- 구현 제안: Redis 임시 정보에 기반한 추가 가입 화면을 제공합니다. PostgreSQL 저장과 Redis 변경은 하나의 원자적 트랜잭션이 아닙니다.
- Redis에 접근할 수 없으면 `503`으로 응답하고 새 토큰을 주지 않습니다. 재시작으로 임시 정보가 사라지면 소셜 인증부터 다시 시작합니다. 이미 DB 저장이 끝났다면 제공자 식별자로 기존 계정을 찾아 중복 가입을 막습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 소셜 가입 화면
    participant authFlow as 바톤 인증 처리
    participant loginStore as Redis
    participant mainDb as PostgreSQL
    webClient->>authFlow: 가입 임시 요청·역할·약관 제출
    authFlow->>loginStore: 검증된 제공자 신원과 만료 확인
    loginStore-->>authFlow: 유효한 가입 임시 정보
    authFlow->>authFlow: 역할과 필수 약관 검사
    authFlow->>mainDb: 회원·소셜 수단·약관 동의 저장
    mainDb-->>authFlow: DB 트랜잭션 완료
    authFlow->>authFlow: 새 sid와 refresh 토큰 생성 및 해시 계산
    authFlow->>loginStore: 가입 임시 정보 종료 및 해시와 로그인 기록 저장
    alt 저장 성공
        authFlow-->>webClient: 토큰 쿠키와 가입 완료 안내
    else Redis 접근 실패
        authFlow-->>webClient: 503 새 토큰 없이 재시도 안내
        Note over authFlow,mainDb: 가입 기록 유지, 재시도 시 기존 회원 확인
    end
```

</details>
