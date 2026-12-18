# 02-2. 인증 메일 재발송

[전체 목차](../README.md) · [이메일 인증 완료](02-email-verification.md)

인증 메일을 받지 못했거나 링크가 만료됐을 때 로그인 이메일로 새 링크를 요청합니다.

<!-- rendered-sequence -->
![인증 메일 재발송](./images/02b-email-verification-resend.svg)

[그림 크게 보기](./images/02b-email-verification-resend.svg)

## 흐름 설명

1. 화면은 `POST /api/v1/email-verifications/resend`의 JSON 본문에 `email`을 보냅니다. 서버는 앞뒤 공백을 없애고 소문자로 바꿉니다.
2. 가입 여부를 먼저 조회합니다. Redis는 등록된 로그인 주소에만 횟수를 기록하며 미가입 주소에는 키를 만들지 않습니다.
3. 한도 안이면 로그인 수단을 잠그고 현재 상태를 다시 확인합니다. 이용 중인 미인증 이메일 회원만 새 링크를 발급받습니다. 가입과 같은 방식으로 요청 ID를 만들고 토큰 해시를 저장합니다.
4. 커밋이 끝나면 발송 창구에 요청합니다. 발송이 실패해도 가입과 새 링크는 유지됩니다. 실제 외부 메일은 Amazon SES를 연결한 뒤부터 발송됩니다.
5. 정상 접수, 미가입, 이미 인증한 주소, 발급 대상이 아닌 회원, 한도 초과 모두 본문 없이 `204`를 반환합니다. 형식 오류는 `400 REQUEST_INVALID`, Redis 장애는 가입 여부와 관계없이 `503 SERVICE_UNAVAILABLE`입니다.

## 설계 메모

- 최초 가입 발송을 제외하고 같은 주소에 1분에 1회, 최근 24시간에 5회까지 허용합니다. 정확히 1분이 지나면 다시 요청할 수 있고 24시간 전 기록은 한도에서 빠집니다.
- Redis의 정렬 집합에 허용한 시각을 저장합니다. 키에는 이메일의 SHA-256 해시를 씁니다. 하나의 스크립트로 지난 기록 제거, 한도 검사, 저장을 처리합니다. 거절한 요청은 대기 시간을 연장하지 않습니다.
- 한도는 발송 요청 수 기준입니다. DB 저장이나 메일 발송이 실패해도 이미 예약한 횟수는 돌려주지 않습니다. [Redis 재시작](../../infrastructure.md#5-데이터-보존과-복구) 시 횟수는 초기화됩니다. PostgreSQL의 링크 유효성은 유지됩니다.
- 재발송만으로 기존 링크를 취소하지 않습니다. 다른 사람이 재발송을 요청하거나 메일 도착이 늦어져도 기존 링크를 쓸 수 있습니다. 하나로 인증하면 나머지 이메일 인증 링크도 즉시 닫힙니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant screen as 로그인 화면
    participant server as 바톤 인증 처리
    participant db as PostgreSQL
    participant redis as Redis
    participant mail as 메일 발송 창구
    screen->>server: 로그인 이메일 제출
    server->>db: 주소 등록 여부 조회
    db-->>server: 조회 결과
    server->>redis: 최근 1분과 24시간 한도 검사
    redis-->>server: 재발송 허용 여부
    opt 한도 내 미인증 회원
        server->>db: 로그인 수단 잠금 및 재확인
        server->>db: 새 요청과 토큰 해시 저장
        db-->>server: 커밋 완료
        server->>mail: 새 링크의 발송 요청
    end
    server-->>screen: 204 응답
```

</details>
