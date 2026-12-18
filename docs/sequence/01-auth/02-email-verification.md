# 02. 이메일 인증 완료

[전체 목차](../README.md)

가입 이메일의 소유를 확인하고 링크를 한 번만 사용합니다. 메일을 받지 못했으면 [인증 메일 재발송](02b-email-verification-resend.md)을 요청합니다.

<!-- rendered-sequence -->
![02. 이메일 인증 완료](./images/02-email-verification.svg)

[그림 크게 보기](./images/02-email-verification.svg)

## 흐름 설명

1. 링크를 연 화면은 본인이 신청한 가입인지 먼저 확인하도록 안내합니다. 사용자가 확인하면 `POST /api/v1/email-verifications/confirm` 본문에 `challengeId`(UUID)와 `token`을 보냅니다. 링크를 여는 GET 요청만으로는 인증하지 않습니다.
2. 서버는 요청 ID로 로그인 수단을 찾아 먼저 잠그고, 그다음 인증 요청을 잠급니다. 회원과 로그인 수단, 현재 로그인 주소, 인증 목적, 해시, 만료·사용·무효화 여부를 확인합니다. 만료 여부는 잠금을 얻은 시각 기준입니다.
3. 사용한 링크에는 `consumed_at`을 기록하고, 같은 로그인 수단에 남은 다른 이메일 인증 링크에는 `invalidated_at`을 기록합니다. 비밀번호 재설정 링크는 유지합니다.
4. 같은 트랜잭션에서 `auth_identity.verified_at`을 기록합니다. 알림 이메일이 인증한 로그인 주소와 같고 아직 인증되지 않았으면 `account.email_verified_at`도 채웁니다. 성공 응답은 본문 없는 `204`이며 자동 로그인 없이 로그인 화면으로 안내합니다.

## 설계 메모

- 인증은 이용 상태가 `ACTIVE`인 회원의 미인증 `EMAIL` 로그인 수단에만 허용합니다. 학원 인증 검수는 별도 절차입니다.
- 24시간이 지난 링크, 이미 쓴 링크, 잘못된 토큰과 없는 요청은 모두 `400 ACCOUNT_EMAIL_VERIFICATION_INVALID`로 처리합니다. 요청 형식이 잘못되면 `400 REQUEST_INVALID`입니다.
- 서로 다른 링크로 동시에 요청하더라도 같은 로그인 수단에서 한 번만 성공합니다. 저장이 실패하면 링크 소비와 무효화도 함께 취소됩니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 이메일 인증 화면
    participant authFlow as 바톤 인증 처리
    participant mainDb as PostgreSQL
    webClient->>authFlow: 인증 요청 ID와 토큰 제출
    authFlow->>mainDb: 인증 요청과 연결된 로그인 수단 잠금 조회
    mainDb-->>authFlow: 인증 목적·대상·해시·유효 상태
    authFlow->>authFlow: 토큰·목적·대상·만료 여부 검사
    authFlow->>mainDb: 인증 요청 소비와 이메일 인증 완료 저장
    mainDb-->>authFlow: DB 트랜잭션 완료
    authFlow-->>webClient: 인증 완료와 로그인 안내
```

</details>
