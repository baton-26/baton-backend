# 04-3. 소셜 회원의 알림 이메일 인증

[전체 목차](../README.md) · [요청과 응답](../../social-login-api.md#4-알림-이메일-확인과-변경) · [알림 설정](../../notification-settings-api.md)

```mermaid
sequenceDiagram
    autonumber
    participant U as 로그인한 소셜 회원
    participant A as 바톤 회원 서비스
    participant R as Redis
    participant D as PostgreSQL
    participant E as 메일 발송
    U->>A: 현재 주소 조회 후 새 주소로 인증 요청
    A->>R: 회원과 주소별 발송 한도 확인
    alt 한도 초과
        A-->>U: 204, 기존 링크 유지
    else 발급 가능
        A->>D: 본인 확인 후 이전 알림 인증 요청 종료
        A->>D: 새 주소와 토큰 해시 저장 및 커밋
        A->>E: 인증 메일 요청
        E-->>U: 새 주소에 일회용 링크 전달
    end
    U->>A: 같은 계정에서 링크 확인 후 완료 요청
    A->>D: 회원과 요청 잠금, 목적 및 기한과 토큰 확인
    alt 유효한 링크
        A->>D: 링크 소비, 수신 주소와 확인 시각 함께 저장
        A-->>U: 204, 주소와 설정 다시 조회
    else 타인 또는 잘못된 링크
        A-->>U: 400, 현재 주소 유지
    end
```

## 흐름 설명

1. 제공자에서 이메일을 받지 못했거나 새 주소를 쓰고 싶을 때 사용합니다. [가입 이메일 인증](02-email-verification.md)과 별도입니다.
2. 회원별·주소별로 1분 1회, 최근 24시간 5회까지 허용합니다. 새 링크가 실제로 발급되면 이전 알림 주소 확인 링크는 만료됩니다.
3. 로그인한 본인이 24시간 이내에 확인해야 합니다. 확인 전에는 기존 인증 주소가 유지됩니다. 새 주소는 서버에 저장한 `auth_challenge.target`을 사용합니다.
4. 로그인 수단과 알림 수신 동의, 정보 공개 상태는 그대로입니다. 이전에 건너뛴 메일도 다시 보내지 않습니다.
