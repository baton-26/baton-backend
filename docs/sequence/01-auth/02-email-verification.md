# 02. 이메일 인증 완료

[전체 목차](../README.md)

목적: 가입 이메일의 소유를 확인하고 인증 요청을 한 번만 사용 처리합니다.

<!-- rendered-sequence -->
![02. 이메일 인증 완료](./images/02-email-verification.svg)

[그림 크게 보기](./images/02-email-verification.svg)

## 흐름 설명

1. 사용자가 이메일의 링크를 열면 바톤 화면이 열리고, 화면이 인증 요청 ID와 일회성 토큰을 백엔드에 POST로 전달합니다. 링크 주소를 여는 것(GET)만으로는 인증을 완료하지 않습니다.
2. 백엔드는 요청이 해당 이메일 로그인 수단에 속하는지 확인하고, 해시·목적·만료·사용 완료·무효화 여부를 검사합니다.
3. 검증에 성공하면 인증 요청의 사용 완료와 로그인 수단의 이메일 인증 완료를 함께 저장합니다. 같은 링크를 동시에 제출해도 한 번만 성공해야 합니다.

## 설계 메모

- 관련 테이블: `auth_challenge`, `auth_identity`, 필요 시 `account`의 가입 진행 상태.
- 확정 범위: 인증 요청의 목적과 대상을 검사하고 한 번만 소비합니다. 이메일 인증은 학원 인증 검수나 강사 경력 검증을 대신하지 않습니다.
- 확정 범위: 인증을 마치면 자동으로 로그인시키지 않고 로그인 화면으로 안내합니다. 회원의 이용 상태(`account.status`)는 가입할 때부터 `ACTIVE`이고, 인증 여부는 로그인 수단의 인증 완료 시각(`auth_identity.verified_at`)으로 구분합니다(2026-12-18 확정).
- 실패·만료·재사용 요청은 인증을 완료시키지 않습니다. 링크가 만료됐거나 이미 사용됐으면 인증 메일을 다시 보내는 경로를 안내합니다. 인증번호 입력 방식은 쓰지 않습니다.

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
