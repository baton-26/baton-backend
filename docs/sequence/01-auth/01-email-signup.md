# 01. 이메일 회원가입 요청

[전체 목차](../README.md)

[신규 가입이 열린 경우](../../../infra/scripts/README.md#신규-가입-열기와-닫기)에 미인증 회원과 이메일 로그인 수단을 만들고 이메일 인증 안내를 발송합니다.

가입을 닫으면 웹의 가입 버튼을 비활성화합니다. API도 요청의 기본 형식 검사 후 이메일 중복 조회 전에 `403 ACCOUNT_SIGNUP_DISABLED`로 거절합니다. 회원 정보와 인증 요청을 저장하지 않고 메일도 보내지 않습니다. 이미 가입했다면 [인증을 마치거나](02-email-verification.md) [메일을 다시 받을 수 있습니다](02b-email-verification-resend.md).

<!-- rendered-sequence -->
![01. 이메일 회원가입 요청](./images/01-email-signup.svg)

[그림 크게 보기](./images/01-email-signup.svg)

## 흐름 설명

1. 사용자가 이메일, 비밀번호, 원장 또는 강사 역할, 필수 약관 동의를 제출합니다.
2. 백엔드는 비밀번호와 일회성 인증 토큰의 검증용 해시를 만들고, 회원·로그인 수단·동의·인증 요청을 하나의 DB 트랜잭션으로 저장합니다.
3. DB 저장이 완료되면 인증 메일 발송을 요청하고, 화면에는 인증을 기다리도록 안내합니다. 실제 발송에는 별도 SES 설정이 필요합니다. 학원 검수는 이후에 진행합니다.

## 설계 메모

- 관련 테이블: `account`, `auth_identity`, `terms_acceptance`, `auth_challenge`.
- 확정 범위: 회원당 로그인 수단 하나, 비밀번호와 인증 비밀은 해시로 저장합니다. 중복 가입은 `(provider, provider_subject)` 고유 제약으로도 방지합니다.
- 확정 범위: 미인증 회원을 먼저 만들고 이메일 링크로 인증받습니다. 인증 전에는 로그인할 수 없으며, 로그인 화면에서 인증 메일을 다시 보낼 수 있습니다. 인증번호 입력 방식은 쓰지 않습니다.
- 가입을 열었을 때 이미 가입된 이메일로 가입을 요청하면 `409`로 거절하고, 화면은 "이미 가입된 이메일입니다"라고 안내합니다.
- 인증 링크는 발급 후 24시간 동안 유효합니다. 이메일은 앞뒤 공백을 지우고 소문자로 바꿔 저장하고 비교합니다. [인증 메일 재발송](02b-email-verification-resend.md)은 처음 보낸 메일을 제외하고 1분에 1번, 최근 24시간에 5번까지입니다. 화면에는 유효 시간을 숫자로 적지 않고 "일정 시간이 지나면 링크가 만료돼요."라고 안내합니다.
- 확정 범위(2026-12-18): 비밀번호는 8자 이상, 72바이트 이하이고 문자 조합 조건은 없습니다. bcrypt 해시로 저장합니다. 필수 약관은 서비스 이용약관과 개인정보 처리방침이고, 소식·제안 이메일 수신 동의는 선택입니다. 가입자가 본 약관 버전(첫 버전 `0.1`)을 함께 받아 서버의 현재 버전과 다르면 거절합니다.
- 확정 범위(2026-12-18): API는 `POST /api/v1/accounts`입니다. 성공하면 `201`과 회원 ID를 줍니다. 가입 직후 회원의 이용 상태는 `ACTIVE`이고 로그인 수단은 미인증입니다. 인증 메일 발송은 커밋 뒤에 요청하며, 실패해도 가입을 되돌리지 않습니다.
- 메일 발송은 DB 트랜잭션 밖에서 실행합니다. 발송 실패 시 회원 생성까지 되돌리지 않고 재발송 경로를 제공해야 합니다. 링크 토큰 원문은 로그에 남기지 않습니다.
- `바톤 인증 처리`는 한 백엔드 내부 역할이며 별도 서비스가 아닙니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 가입 화면
    participant authFlow as 바톤 인증 처리
    participant mainDb as PostgreSQL
    participant mailSender as 이메일 발송 서비스
    webClient->>authFlow: 이메일·비밀번호·역할·약관 제출
    authFlow->>authFlow: 입력 검사와 비밀번호 해시 생성
    authFlow->>authFlow: 인증 토큰과 검증용 해시 생성
    authFlow->>mainDb: 회원·로그인 수단·동의·인증 요청 저장
    mainDb-->>authFlow: DB 트랜잭션 완료
    authFlow->>mailSender: 인증 링크 발송 요청
    mailSender-->>authFlow: 인증 메일 발송 접수 결과
    authFlow-->>webClient: 이메일 인증 대기 안내
```

</details>
